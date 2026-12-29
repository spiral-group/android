/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.spiral.presence.SpiralLastSeen
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.api.spiral.presence.SpiralUserPresence
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import io.element.android.libraries.spiralrules.presence.Presence
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import timber.log.Timber
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Others' presence, asked of the server for the users the screens show, while the app is in the foreground (W10 § 7.5, iOS
 * `PresenceObserverService.swift`): the screen's person every [personInterval], list rows every [rowInterval], on a [tick]; at most
 * [maxConcurrentRequests] at once; never [ownUserId], nor whom Rust calls a bridge's puppet or bot ([accountKind]); a 403 keeps a user out for [forbiddenCooldown].
 *
 * Sliding sync carries nobody's presence (MSC4186 leaves it for later), so the users on screen are asked one by one, and only they. What
 * the server answers, exact or a coarse bucket, is what is shown (ADR-0084). A failed read is never "offline": the last answer stays.
 */
@SingleIn(SessionScope::class)
class PolledPeoplePresence(
    private val presenceService: SpiralPresenceService,
    private val ownUserId: UserId,
    private val accountKind: (String) -> SpiralAccountKind,
    private val isInForeground: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val now: () -> Instant,
    private val tick: Duration = 5.seconds,
    private val personInterval: Duration = 10.seconds,
    private val rowInterval: Duration = 30.seconds,
    maxConcurrentRequests: Int = 4,
    private val forbiddenCooldown: Duration = 10.minutes,
) : PeoplePresence {
    @Inject
    constructor(
        presenceService: SpiralPresenceService,
        matrixClient: MatrixClient,
        appForegroundStateService: AppForegroundStateService,
        @SessionCoroutineScope scope: CoroutineScope,
    ) : this(
        presenceService = presenceService,
        ownUserId = matrixClient.sessionId,
        accountKind = matrixClient.spiral::accountKind,
        isInForeground = appForegroundStateService.isInForeground,
        scope = scope,
        now = Instant::now,
    )

    /** Whom a screen shows: its person ([isPerson]), or a list's rows. */
    private class Interest(val users: Set<UserId>, val isPerson: Boolean)

    private val nextInterest = AtomicLong()
    private val interests = MutableStateFlow<Map<Long, Interest>>(emptyMap())

    /** Every answer kept, by user; who isn't there isn't known. */
    private val known = MutableStateFlow<Map<UserId, Presence>>(emptyMap())

    /** Guards the bookkeeping below. */
    private val mutex = Mutex()
    private val lastAsked = mutableMapOf<UserId, Instant>()
    private val inFlight = mutableSetOf<UserId>()
    private val forbiddenUntil = mutableMapOf<UserId, Instant>()
    private val requests = Semaphore(maxConcurrentRequests)

    init {
        scope.launch { poll() }
    }

    override fun observe(users: Set<UserId>): Flow<Set<UserId>> = interestIn(users, isPerson = false)
        .map { presences -> presences.filterValues { it.isOnline }.keys }
        .distinctUntilChanged()

    override fun observeRows(users: Set<UserId>): Flow<Map<UserId, Presence>> = interestIn(users, isPerson = false)

    override fun observePerson(user: UserId): Flow<Presence?> = interestIn(setOf(user), isPerson = true)
        .map { it[user] }
        .distinctUntilChanged()

    /** What is known of [users], as long as it is collected; they are asked for meanwhile. */
    private fun interestIn(users: Set<UserId>, isPerson: Boolean): Flow<Map<UserId, Presence>> = flow {
        val id = nextInterest.incrementAndGet()
        interests.update { it + (id to Interest(users, isPerson)) }
        try {
            emitAll(known.map { all -> all.filterKeys(users::contains) }.distinctUntilChanged())
        } finally {
            interests.update { it - id }
        }
    }

    /**
     * Asks for whoever is due every [tick], while the app is in the foreground and a screen shows someone. A change of whom the screens
     * show asks the newly shown at once; a return to the foreground asks everyone shown again, as what was read before is old news.
     */
    private suspend fun poll() {
        var wasInForeground = true
        combine(isInForeground.distinctUntilChanged(), interests) { foreground, interests -> foreground to interests }
            .collectLatest { (foreground, interests) ->
                if (foreground && !wasInForeground) mutex.withLock { lastAsked.clear() }
                wasInForeground = foreground
                if (!foreground || interests.isEmpty()) return@collectLatest
                while (true) {
                    askWhoIsDue(interests.values)
                    delay(tick)
                }
            }
    }

    /** Starts a round for the users due now who aren't being asked already. The round outlives a change of whom the screens show. */
    private suspend fun askWhoIsDue(interests: Collection<Interest>) {
        val startedAt = now()
        val due = mutex.withLock {
            val people = interests.filter { it.isPerson }.flatMapTo(mutableSetOf()) { it.users }
            interests.flatMapTo(mutableSetOf()) { it.users }
                .filter { user -> isAskable(user, startedAt) && isDue(user, startedAt, isPerson = user in people) }
                .also { due ->
                    inFlight += due
                    due.forEach { lastAsked[it] = startedAt }
                }
        }
        if (due.isNotEmpty()) scope.launch { askRound(due) }
    }

    /** Never oneself, nor whom Rust calls a bridge's puppet or bot, nor one asked now, nor one the server refused a while ago. Under [mutex]. */
    private fun isAskable(user: UserId, at: Instant): Boolean = user != ownUserId &&
        accountKind(user.value) != SpiralAccountKind.BRIDGE &&
        user !in inFlight &&
        forbiddenUntil[user]?.let { !at.isBefore(it) } ?: true

    /** Under [mutex]. */
    private fun isDue(user: UserId, at: Instant, isPerson: Boolean): Boolean {
        val last = lastAsked[user] ?: return true
        val interval = if (isPerson) personInterval else rowInterval
        return at.toEpochMilli() - last.toEpochMilli() >= interval.inWholeMilliseconds
    }

    /** Asks [users], a few at a time, and keeps the round's answers at once, so a list draws once per round. */
    private suspend fun askRound(users: List<UserId>) {
        val answers = try {
            coroutineScope {
                users.map { user -> async { user to requests.withPermit { presenceService.getPresence(user) } } }.awaitAll()
            }
        } finally {
            mutex.withLock { inFlight -= users.toSet() }
        }
        val answeredAt = now()
        val refused = mutableSetOf<UserId>()
        val read = mutableMapOf<UserId, Presence>()
        answers.forEach { (user, answer) ->
            answer.fold(
                onSuccess = { read[user] = it.toPresence(answeredAt) },
                onFailure = { error ->
                    if (error.isForbidden()) {
                        refused += user
                    } else {
                        // What was read before stays: a failure is never "offline". Its message names the user: not logged
                        Timber.w("A presence read failed: ${error::class.simpleName}")
                    }
                },
            )
        }
        if (refused.isNotEmpty()) {
            val until = answeredAt.plusMillis(forbiddenCooldown.inWholeMilliseconds)
            mutex.withLock { refused.forEach { forbiddenUntil[it] = until } }
        }
        known.update { before ->
            val after = before.toMutableMap()
            // An answer that shows the same isn't news: the one kept spares every screen a redraw per poll
            read.forEach { (user, presence) -> if (after[user]?.isEquivalent(presence) != true) after[user] = presence }
            // No shared room, or no such user (the server says the same of both): what was known of them goes
            after -= refused
            after
        }
    }
}

private fun Throwable.isForbidden(): Boolean = (this as? ClientException.MatrixApi)?.kind == ErrorKind.Forbidden

private fun SpiralUserPresence.toPresence(receivedAt: Instant) = Presence(
    state = when (state) {
        SpiralPresenceState.ONLINE -> Presence.State.Online
        SpiralPresenceState.UNAVAILABLE -> Presence.State.Unavailable
        SpiralPresenceState.OFFLINE -> Presence.State.Offline
    },
    lastActiveAgoMillis = lastActiveAgo?.inWholeMilliseconds,
    currentlyActive = currentlyActive == true,
    lastSeenBucket = when (lastSeen) {
        SpiralLastSeen.RECENTLY -> Presence.LastSeenBucket.Recently
        SpiralLastSeen.WITHIN_WEEK -> Presence.LastSeenBucket.WithinWeek
        SpiralLastSeen.WITHIN_MONTH -> Presence.LastSeenBucket.WithinMonth
        SpiralLastSeen.LONG_AGO -> Presence.LastSeenBucket.LongAgo
        null -> null
    },
    receivedAt = receivedAt,
    isAgent = SpiralAgentId.kind(userId.value) != null,
)

/** The session's [PeoplePresence]: the one [PolledPeoplePresence] of the session, which every screen shares. */
@ContributesBinding(SessionScope::class)
class DefaultPeoplePresence(polled: PolledPeoplePresence) : PeoplePresence by polled
