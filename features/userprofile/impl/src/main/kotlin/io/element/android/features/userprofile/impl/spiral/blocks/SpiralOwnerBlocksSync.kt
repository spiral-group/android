/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.impl.spiral.blocks

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.userprofile.api.spiral.OwnerBlocksResync
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.IgnoredUsersBody
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Decision 98: blocking a person in the messenger makes the owner's agents ignore them too, and unblocking there lifts that
 * (`OwnerBlocksSync.swift`). The whole ignore list is sent, `PUT /me/ignored-users`:
 *
 * - only a list the server gave: [MatrixClient.ignoredUsersFlow] starts empty and stays empty after a failed fetch, so it only says
 *   that something may have changed, and the list is read ([MatrixClient.readIgnoredUsers]). A failed read sends nothing and is
 *   tried again on the backoff below: an empty list would unblock everyone for the agents;
 * - a burst of changes is one PUT (1 s debounce), one PUT at a time, and the latest list goes last;
 * - not before the first sync of the launch, and then once on every launch: once per Matrix client, not once per session graph,
 *   which is made anew with every activity the system recreates ([OwnerBlocksSentMemory]);
 * - a failed PUT stays pending and is tried again, each failure in a row waiting twice as long, 5 s to 5 min; a new list or a resync goes
 *   at once. A refusal of the request (400) drops it until the list changes or is resynced. A 403 or 404 is not the route's answer (a
 *   proxy, a deploy) and is retried: dropping it would let the agents talk to someone just blocked. A 401 stops it for the session;
 * - again on [resync].
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@SingleIn(SessionScope::class)
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
@ContributesBinding(SessionScope::class, binding = binding<OwnerBlocksResync>())
class SpiralOwnerBlocksSync(
    private val client: MatrixClient,
    private val platform: AgentPlatformClient,
    private val memory: OwnerBlocksSentMemory,
    private val timeSource: TimeSource.WithComparableMarks,
    private val debounce: Duration,
    private val firstRetryDelay: Duration,
    private val longestRetryDelay: Duration,
) : SpiralSessionTask, OwnerBlocksResync {
    @Inject
    constructor(client: MatrixClient, platform: AgentPlatformClient, memory: OwnerBlocksSentMemory) : this(
        client = client,
        platform = platform,
        memory = memory,
        timeSource = TimeSource.Monotonic,
        debounce = 1.seconds,
        firstRetryDelay = 5.seconds,
        longestRetryDelay = 5.minutes,
    )

    private sealed interface Event {
        data class Read(val list: Set<String>) : Event
        data object Resync : Event
    }

    /** Outlives a run: what was read while no run was there is handled by the next. */
    private val events = Channel<Event>(Channel.UNLIMITED)

    /** The client's, shared by every session graph's sync: what went, and the resyncs asked through any of them. */
    private val blocks = memory.of(client)

    /** The resyncs this instance has answered; one asked while it didn't run is answered by its next run. */
    private var resyncsHandled = blocks.resyncs.value

    // Touched by one run's loop only.
    private var latestList: Set<String>? = null
    private var pendingList: Set<String>? = null
    private var retryDelay: Duration? = null
    private var isSignedOut = false

    override fun resync() {
        blocks.resync()
    }

    override suspend fun run() = coroutineScope {
        // The first sync of the launch may change what the server had cached: nothing goes before it
        client.roomListService.state.first { it == RoomListService.State.Running }
        // A list that still waited to go when this instance's last run ended may be older than what the server has now: it is
        // read anew instead (the PUT that failed left the client knowing nothing of what the agents have, ClientBlocks.forget)
        if (pendingList != null) {
            pendingList = null
            latestList = null
        }
        // What this client sent already, through an earlier session graph, with no resync asked since: not read and sent again
        val known = blocks.current()
        if (known != null) latestList = known
        launch { forwardResyncs() }
        launch { readOnEveryChange(known) }
        writeLoop()
    }

    private suspend fun forwardResyncs() {
        blocks.resyncs.collect { count ->
            if (count > resyncsHandled) {
                resyncsHandled = count
                events.send(Event.Resync)
            }
        }
    }

    /**
     * Each change of the account's list, debounced, is read from the server; a newer change cancels a read still trying. The flow's
     * first value is a change too, unless it is the list this client sent already: a new session graph has nothing new to read then.
     */
    private suspend fun readOnEveryChange(known: Set<String>?) {
        var isFirst = true
        client.ignoredUsersFlow.debounce(debounce).collectLatest { seen ->
            val wasFirst = isFirst
            isFirst = false
            if (wasFirst && known != null && seen.mapTo(HashSet()) { it.value } == known) return@collectLatest
            var wait: Duration? = null
            while (true) {
                val read = client.readIgnoredUsers().getOrNull()
                if (read != null) {
                    events.send(Event.Read(read.map { it.value }.toSet()))
                    return@collectLatest
                }
                val next = nextDelay(wait)
                wait = next
                Timber.w("The ignore list couldn't be read: nothing sent to the agents, read again in $next")
                delay(next)
            }
        }
    }

    private suspend fun writeLoop() {
        // No PUT before it: a new list or a resync makes it now, a failure later
        var notBefore = timeSource.markNow()
        fun apply(event: Event) {
            val list = when (event) {
                is Event.Read -> event.list.takeIf { it != latestList }?.also { latestList = it }
                Event.Resync -> latestList
            } ?: return
            pendingList = list
            notBefore = timeSource.markNow()
        }
        while (true) {
            val wait = (-notBefore.elapsedNow()).coerceAtLeast(Duration.ZERO)
            // A timeout and a receive in one select: an event taken is never dropped by the timeout
            val event = if (pendingList == null || isSignedOut) {
                events.receive()
            } else {
                select<Event?> {
                    events.onReceive { it }
                    onTimeout(wait) { null }
                }
            }
            event?.let(::apply)
            // What else waits is applied first, so that the PUT carries the latest list
            generateSequence { events.tryReceive().getOrNull() }.forEach(::apply)
            val list = pendingList
            if (list != null && !isSignedOut && !notBefore.hasNotPassedNow()) {
                put(list)?.let { notBefore = timeSource.markNow() + it }
            }
        }
    }

    /** Sends [list], after any PUT of the client's still on its way ([ClientBlocks.sending]); the wait before it is sent again, or `null`. */
    private suspend fun put(list: Set<String>): Duration? = blocks.sending.withLock {
        val resyncsBefore = blocks.resyncs.value
        settle(list, resyncsBefore, send(list))
    }

    // Under the client's sending lock: what the agents have is written down before another PUT may go
    private fun settle(list: Set<String>, resyncsBefore: Int, outcome: Outcome): Duration? {
        when (outcome) {
            Outcome.Sent -> {
                blocks.remember(list, resyncsBefore)
                retryDelay = null
                // A change or a resync during the PUT is still in the channel, and goes next
                pendingList = null
            }
            Outcome.Refused -> {
                Timber.e("The platform refused the ignore list; not sent again until it changes")
                pendingList = null
            }
            Outcome.SignedOut -> {
                Timber.w("The platform refused the session: the ignore list waits for the next one")
                isSignedOut = true
            }
            is Outcome.Failed -> {
                // It may have landed, or not: what the agents have isn't known any more
                blocks.forget()
                val delay = nextDelay(retryDelay)
                retryDelay = delay
                Timber.e("Failed sending the ignore list to the agents (${outcome.reason}), again in $delay")
                return delay
            }
        }
        return null
    }

    private sealed interface Outcome {
        data object Sent : Outcome
        data object Refused : Outcome
        data object SignedOut : Outcome
        data class Failed(val reason: String) : Outcome
    }

    /** Runs to its end even when the run is cancelled meanwhile: what the server took is what it took. */
    private suspend fun send(list: Set<String>): Outcome = withContext(NonCancellable) {
        val result = runCatchingExceptions { platform.me.putMyIgnoredUsers(IgnoredUsersBody(list.sorted())) }
            .getOrElse { return@withContext Outcome.Failed(it::class.simpleName.orEmpty()) }
        when (val error = (result as? AgentPlatformResult.Failure)?.error) {
            null, is AgentPlatformError.Decoding -> Outcome.Sent
            is AgentPlatformError.Http -> when (error.status) {
                400 -> Outcome.Refused
                401 -> Outcome.SignedOut
                else -> Outcome.Failed("HTTP ${error.status}")
            }
            is AgentPlatformError.InvalidRequest -> Outcome.Refused
            is AgentPlatformError.NoPlatform -> Outcome.SignedOut
            is AgentPlatformError.Network -> Outcome.Failed("network")
        }
    }

    private fun nextDelay(previous: Duration?): Duration = previous?.let { minOf(it * 2, longestRetryDelay) } ?: firstRetryDelay
}
