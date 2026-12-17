/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.presence

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.logout.api.BeforeSignOut
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.PerClientMemory
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import io.element.android.libraries.preferences.api.store.SessionPreferencesStore
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * What the person's own presence says (W10 § 7.5, iOS `PresenceService.swift`): online while the app is in the foreground, away in the
 * background, offline whenever they don't share it.
 */
internal fun ownPresenceFor(isInForeground: Boolean, isSharing: Boolean): SpiralPresenceState = when {
    !isSharing -> SpiralPresenceState.OFFLINE
    isInForeground -> SpiralPresenceState.ONLINE
    else -> SpiralPresenceState.UNAVAILABLE
}

/**
 * Tells the server the person's own presence while the session runs. Nothing in upstream sends it.
 *
 * - Foreground is the process's ([AppForegroundStateService], `ProcessLifecycleOwner`): a notification shade pulled down, or a
 *   recreation, isn't "away".
 * - Sent only when it differs from what the server last took, one request at a time; changes that land meanwhile wait, and only the
 *   latest of them goes.
 * - A request that fails (Synapse allows one presence change in 10 s, so a quick trip out of the app and back is refused) is tried
 *   again after [firstRetryDelay], doubling up to [longestRetryDelay], as long as it is still what the app wants.
 * - A sign-out the person asked for sends `offline` first ([OwnPresenceBeforeSignOut]), and nothing else while it runs. If the server
 *   refuses it and the person stays, what the app wants is reported again.
 * - What the server has is the client's ([ClientPresence]), not this graph's: a recreated activity's session graph, which makes this anew,
 *   sends nothing the server already has. A new client, a sign-in or a launch, sends its presence once.
 */
@SingleIn(SessionScope::class)
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
class OwnPresenceReporter(
    private val presenceService: SpiralPresenceService,
    private val appForegroundStateService: AppForegroundStateService,
    private val sessionPreferencesStore: SessionPreferencesStore,
    matrixClient: MatrixClient,
    memory: OwnPresenceMemory,
    private val firstRetryDelay: Duration,
    private val longestRetryDelay: Duration,
) : SpiralSessionTask {
    @Inject
    constructor(
        presenceService: SpiralPresenceService,
        appForegroundStateService: AppForegroundStateService,
        sessionPreferencesStore: SessionPreferencesStore,
        matrixClient: MatrixClient,
        memory: OwnPresenceMemory,
    ) : this(
        presenceService = presenceService,
        appForegroundStateService = appForegroundStateService,
        sessionPreferencesStore = sessionPreferencesStore,
        matrixClient = matrixClient,
        memory = memory,
        firstRetryDelay = 10.seconds,
        longestRetryDelay = 2.minutes,
    )

    /** The client's: what the server took last, one request at a time and a sign-out under way, whichever graph's reporter it was. */
    private val clientPresence = memory.of(matrixClient)

    /** What the app wants, and how many times a refused sign-out asked for it again. */
    private data class Wanted(val state: SpiralPresenceState, val asked: Int)

    private val wanted = MutableStateFlow<Wanted?>(null)

    override suspend fun run(): Unit = coroutineScope {
        launch {
            combine(
                appForegroundStateService.isInForeground,
                sessionPreferencesStore.isSharePresenceEnabled(),
                clientPresence.refusedSignOuts,
            ) { isInForeground, isSharing, asked -> Wanted(ownPresenceFor(isInForeground, isSharing), asked) }
                .collect { wanted.value = it }
        }
        // A state flow keeps only the latest change while one is being sent
        wanted.filterNotNull().collect { want ->
            var retryDelay = firstRetryDelay
            while (wanted.value == want && !clientPresence.isSigningOut && !send(want.state)) {
                // A change ends the wait: it is sent instead
                withTimeoutOrNull(retryDelay) { wanted.first { it != want } }
                retryDelay = (retryDelay * 2).coerceAtMost(longestRetryDelay)
            }
        }
    }

    /** Before a sign-out: `offline`, after the request in flight, and nothing else until [signOutRefused]. */
    suspend fun signOut() {
        clientPresence.isSigningOut = true
        send(SpiralPresenceState.OFFLINE)
    }

    /** The person stays: what the app wants is reported again. */
    fun signOutRefused() {
        clientPresence.isSigningOut = false
        // The client's, so it reaches whichever graph's reporter runs now: the sign-out may have started in a graph recreated since
        clientPresence.refusedSignOuts.update { it + 1 }
    }

    /** True once the server has [state]. */
    private suspend fun send(state: SpiralPresenceState): Boolean = clientPresence.sending.withLock {
        if (state == clientPresence.lastSent) return@withLock true
        // Unknown until the server answers: cancelled mid-way, the server may or may not have taken it, so the next one is sent whatever it is
        clientPresence.lastSent = null
        presenceService.setOwnPresence(state, immediate = true)
            .onSuccess { clientPresence.lastSent = state }
            .onFailure { Timber.w(it, "Could not set the own presence to $state") }
            .isSuccess
    }
}

/** What the server has of the client's own presence, kept per Matrix client, beyond the session graphs made over it. */
class ClientPresence {
    /** One request at a time, whichever graph's reporter sends it. */
    val sending = Mutex()

    /** What the server took last; `null` when unknown. Under [sending]. */
    var lastSent: SpiralPresenceState? = null

    /** From a sign-out's `offline` until the server refuses that sign-out: nothing else is sent. */
    @Volatile var isSigningOut = false

    /** Grows by one with every refused sign-out; each asks the reporter running now to report what the app wants again. */
    val refusedSignOuts = MutableStateFlow(0)
}

/**
 * Each client's [ClientPresence] ([PerClientMemory]): a recreated activity's new session graph sends nothing the server already has, and a
 * new client, a sign-in or a launch, sends its presence once more.
 */
@SingleIn(AppScope::class)
@Inject
class OwnPresenceMemory : PerClientMemory<ClientPresence>(::ClientPresence)

/** The presence goes offline before a sign-out the person asked for (A16-A17-A20 § 2.3). */
@ContributesIntoSet(SessionScope::class, binding = binding<BeforeSignOut>())
class OwnPresenceBeforeSignOut(
    private val reporter: OwnPresenceReporter,
) : BeforeSignOut {
    override suspend fun run() = reporter.signOut()

    override fun onSignOutRefused() = reporter.signOutRefused()
}
