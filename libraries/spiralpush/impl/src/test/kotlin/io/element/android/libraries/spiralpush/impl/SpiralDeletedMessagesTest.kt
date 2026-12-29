/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A13 § 9.4: Firebase dropped what it kept; every account syncs once, and the flag that keeps the syncs running is reset after. */
class SpiralDeletedMessagesTest {
    private val alice = SessionId("@alice:spiral.md")
    private val bob = SessionId("@bob:spiral.md")

    @Test
    fun `every account is restored, the syncs run for a while, then the flag is reset`() = runTest {
        val restored = mutableListOf<SessionId>()
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        val sut = SpiralDeletedMessages(
            sessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = alice.value), aSessionData(sessionId = bob.value))),
            matrixClientProvider = FakeMatrixClientProvider {
                restored += it
                Result.success(FakeMatrixClient(sessionId = it))
            },
            appForegroundStateService = foreground,
        )
        val job = launch { sut() }
        runCurrent()
        assertThat(restored).containsExactly(alice, bob)
        assertThat(foreground.isSyncingNotificationEvent.value).isTrue()
        advanceTimeBy(SpiralDeletedMessages.SYNC_TIME.inWholeMilliseconds - 1)
        assertThat(foreground.isSyncingNotificationEvent.value).isTrue()
        advanceTimeBy(2)
        runCurrent()
        assertThat(job.isCompleted).isTrue()
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()
    }

    @Test
    fun `an account that can't be restored doesn't stop the others, and the flag is reset`() = runTest {
        val restored = mutableListOf<SessionId>()
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        val sut = SpiralDeletedMessages(
            sessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = alice.value), aSessionData(sessionId = bob.value))),
            matrixClientProvider = FakeMatrixClientProvider {
                if (it == alice) Result.failure(IllegalStateException("no")) else Result.success(FakeMatrixClient(sessionId = it).also { _ -> restored += it })
            },
            appForegroundStateService = foreground,
        )
        sut()
        assertThat(restored).containsExactly(bob)
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()
    }

    @Test
    fun `the flag is reset when restoring throws, and no account sets nothing`() = runTest {
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        val throwing = SpiralDeletedMessages(
            sessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = alice.value))),
            matrixClientProvider = FakeMatrixClientProvider { error("boom") },
            appForegroundStateService = foreground,
        )
        val thrown = try {
            throwing()
            false
        } catch (expected: IllegalStateException) {
            true
        }
        assertThat(thrown).isTrue()
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()

        val seen = mutableListOf<Boolean>()
        val none = FakeAppForegroundStateService(initialForegroundValue = false)
        val job = launch { none.isSyncingNotificationEvent.collect { seen += it } }
        runCurrent()
        SpiralDeletedMessages(InMemorySessionStore(), FakeMatrixClientProvider(), none)()
        runCurrent()
        job.cancel()
        assertThat(seen).containsExactly(false)
    }

    @Test
    fun `accounts that can't be read set nothing`() = runTest {
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        val store = object : SessionStore by InMemorySessionStore() {
            override suspend fun getAllSessions(): List<SessionData> = error("disk")
        }
        SpiralDeletedMessages(store, FakeMatrixClientProvider(), foreground)()
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()
    }
}
