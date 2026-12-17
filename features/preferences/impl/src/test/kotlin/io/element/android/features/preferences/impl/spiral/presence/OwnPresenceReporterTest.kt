/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.presence

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState.OFFLINE
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState.ONLINE
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState.UNAVAILABLE
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralPresenceService
import io.element.android.libraries.preferences.test.InMemorySessionPreferencesStore
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class OwnPresenceReporterTest {
    private val foreground = FakeAppForegroundStateService(initialForegroundValue = true)
    private val preferences = InMemorySessionPreferencesStore(isSharePresenceEnabled = true)
    private val sent = mutableListOf<Pair<SpiralPresenceState, Boolean>>()
    private val client = FakeMatrixClient()
    private val memory = OwnPresenceMemory()

    @Test
    fun `the rule - online in the foreground, away in the background, offline when not shared`() {
        assertThat(ownPresenceFor(isInForeground = true, isSharing = true)).isEqualTo(ONLINE)
        assertThat(ownPresenceFor(isInForeground = false, isSharing = true)).isEqualTo(UNAVAILABLE)
        assertThat(ownPresenceFor(isInForeground = true, isSharing = false)).isEqualTo(OFFLINE)
        assertThat(ownPresenceFor(isInForeground = false, isSharing = false)).isEqualTo(OFFLINE)
    }

    @Test
    fun `the app going to the background and back sends away, then online, each at once`() = runTest {
        val reporter = aReporter()
        val run = launch { reporter.run() }
        advanceUntilIdle()
        foreground.isInForeground.value = false
        advanceUntilIdle()
        foreground.isInForeground.value = true
        advanceUntilIdle()

        assertThat(sent).containsExactly(ONLINE to true, UNAVAILABLE to true, ONLINE to true).inOrder()
        run.cancel()
    }

    @Test
    fun `turning sharing off sends offline, in the foreground and in the background alike`() = runTest {
        val reporter = aReporter()
        val run = launch { reporter.run() }
        advanceUntilIdle()
        preferences.setSharePresence(false)
        advanceUntilIdle()
        foreground.isInForeground.value = false
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE).inOrder()
        run.cancel()
    }

    @Test
    fun `changes while a request is in flight wait for it, and only the latest of them is sent`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val reporter = aReporter(setOwnPresence = { state ->
            if (state == ONLINE) answer.await()
        })
        val run = launch { reporter.run() }
        runCurrent()
        // ONLINE is in flight; three changes land meanwhile
        foreground.isInForeground.value = false
        runCurrent()
        foreground.isInForeground.value = true
        runCurrent()
        preferences.setSharePresence(false)
        runCurrent()
        assertThat(sent.map { it.first }).containsExactly(ONLINE)

        answer.complete(Unit)
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE).inOrder()
        run.cancel()
    }

    @Test
    fun `a run started again with the session's screens doesn't send what the server already took`() = runTest {
        val reporter = aReporter()
        val first = launch { reporter.run() }
        advanceUntilIdle()
        first.cancel()

        val second = launch { reporter.run() }
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE)
        second.cancel()
    }

    // Hardening 5: the session graph, and the reporter in it, is made anew with every recreated activity (a font size change)
    @Test
    fun `a new session graph over the same client sends nothing the server already has`() = runTest {
        val first = launch { aReporter().run() }
        advanceUntilIdle()
        first.cancel()

        val recreated = launch { aReporter().run() }
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE)
        recreated.cancel()
    }

    @Test
    fun `after a recreation a real change is still sent - background, then foreground`() = runTest {
        val first = launch { aReporter().run() }
        advanceUntilIdle()
        first.cancel()
        val recreated = launch { aReporter().run() }
        advanceUntilIdle()
        foreground.isInForeground.value = false
        advanceUntilIdle()
        foreground.isInForeground.value = true
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, UNAVAILABLE, ONLINE).inOrder()
        recreated.cancel()
    }

    @Test
    fun `a new client, a sign-in or a launch, sends its presence again`() = runTest {
        val first = launch { aReporter().run() }
        advanceUntilIdle()
        first.cancel()

        val signedIn = launch { aReporter(client = FakeMatrixClient()).run() }
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, ONLINE)
        signedIn.cancel()
    }

    @Test
    fun `a graph made during a sign-out sends nothing but its offline`() = runTest {
        val first = aReporter()
        val run = launch { first.run() }
        advanceUntilIdle()
        OwnPresenceBeforeSignOut(first).run()
        run.cancel()

        val recreated = launch { aReporter().run() }
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE).inOrder()
        recreated.cancel()
    }

    // Hardening 5's review: the refusal reaches the graph that runs now, not only the one the sign-out started in
    @Test
    fun `a sign-out refused after a recreation reports what the app wants again`() = runTest {
        val first = aReporter()
        val run = launch { first.run() }
        advanceUntilIdle()
        OwnPresenceBeforeSignOut(first).run()
        run.cancel()
        val recreated = launch { aReporter().run() }
        advanceUntilIdle()

        OwnPresenceBeforeSignOut(first).onSignOutRefused()
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE, ONLINE).inOrder()
        recreated.cancel()
    }

    @Test
    fun `a refused request is tried again after 10 s, then 20 s, while it is still wanted`() = runTest {
        var refusals = 2
        val reporter = aReporter(result = { if (refusals-- > 0) Result.failure(IllegalStateException("429")) else Result.success(Unit) })
        val run = launch { reporter.run() }
        runCurrent()
        assertThat(sent).hasSize(1)

        advanceTimeBy(10.seconds)
        runCurrent()
        assertThat(sent).hasSize(2)
        advanceTimeBy(19.seconds)
        runCurrent()
        assertThat(sent).hasSize(2)
        advanceTimeBy(1.seconds)
        runCurrent()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, ONLINE, ONLINE)
        advanceTimeBy(10.minutes)
        assertThat(sent).hasSize(3)
        run.cancel()
    }

    @Test
    fun `a change while a refused request waits is sent at once, instead of it`() = runTest {
        val reporter = aReporter(result = { if (sent.size == 1) Result.failure(IllegalStateException("429")) else Result.success(Unit) })
        val run = launch { reporter.run() }
        runCurrent()

        foreground.isInForeground.value = false
        runCurrent()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, UNAVAILABLE).inOrder()
        advanceTimeBy(10.minutes)
        assertThat(sent).hasSize(2)
        run.cancel()
    }

    @Test
    fun `a retry doesn't undo the offline of a sign-out`() = runTest {
        val reporter = aReporter(result = { if (sent.size == 1) Result.failure(IllegalStateException("429")) else Result.success(Unit) })
        val run = launch { reporter.run() }
        runCurrent()

        OwnPresenceBeforeSignOut(reporter).run()
        advanceTimeBy(10.minutes)

        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE).inOrder()
        run.cancel()
    }

    @Test
    fun `a sign-out sends offline after the request in flight, and nothing else until the server refuses it`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val reporter = aReporter(setOwnPresence = { state -> if (state == ONLINE) answer.await() })
        val run = launch { reporter.run() }
        runCurrent()
        val signOut = launch { OwnPresenceBeforeSignOut(reporter).run() }
        runCurrent()
        assertThat(sent.map { it.first }).containsExactly(ONLINE)

        answer.complete(Unit)
        advanceUntilIdle()
        assertThat(signOut.isCompleted).isTrue()
        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE).inOrder()

        // Home pressed while «Signing out…»
        foreground.isInForeground.value = false
        advanceUntilIdle()
        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE).inOrder()

        // The server refused the sign-out, and the person stays
        OwnPresenceBeforeSignOut(reporter).onSignOutRefused()
        advanceUntilIdle()
        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE, UNAVAILABLE).inOrder()
        run.cancel()
    }

    @Test
    fun `a sign-out before anything is wanted still sends only offline`() = runTest {
        val reporter = aReporter()
        OwnPresenceBeforeSignOut(reporter).run()
        val run = launch { reporter.run() }
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(OFFLINE)
        run.cancel()
    }

    @Test
    fun `a request cancelled on its way may have reached the server, so the same state is sent again`() = runTest {
        val reporter = aReporter(setOwnPresence = { state -> if (state == OFFLINE && sent.size == 2) awaitCancellation() })
        val run = launch { reporter.run() }
        advanceUntilIdle()
        // An OFFLINE that hangs is given up (the bound of the steps before a sign-out), after the server may have taken it
        val signOut = launch { OwnPresenceBeforeSignOut(reporter).run() }
        runCurrent()
        signOut.cancel()
        OwnPresenceBeforeSignOut(reporter).onSignOutRefused()
        advanceUntilIdle()

        assertThat(sent.map { it.first }).containsExactly(ONLINE, OFFLINE, ONLINE).inOrder()
        run.cancel()
    }

    private fun aReporter(
        setOwnPresence: suspend (SpiralPresenceState) -> Unit = {},
        result: () -> Result<Unit> = { Result.success(Unit) },
        client: MatrixClient = this.client,
    ): OwnPresenceReporter {
        val service = object : SpiralPresenceService by FakeSpiralPresenceService() {
            override suspend fun setOwnPresence(state: SpiralPresenceState, immediate: Boolean): Result<Unit> {
                sent += state to immediate
                setOwnPresence(state)
                return result()
            }
        }
        return OwnPresenceReporter(
            presenceService = service,
            appForegroundStateService = foreground,
            sessionPreferencesStore = preferences,
            matrixClient = client,
            memory = memory,
            firstRetryDelay = 10.seconds,
            longestRetryDelay = 2.minutes,
        )
    }
}
