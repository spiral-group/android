/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.appnav.session.MatrixSessionCache
import io.element.android.appnav.session.SyncOrchestrator
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.features.migration.test.FakeAppMigrationRunner
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.auth.MatrixAuthenticationService
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.auth.FakeMatrixAuthenticationService
import io.element.android.libraries.matrix.test.room.FakeRoomLeaveWork
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.appnavstate.test.FakeActiveRoomsHolder
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The early restore of a cold start (cold-start-research.md § 5 row 5), against the real session cache the root uses. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpiralSessionPrewarmTest {
    private val restores = mutableListOf<String>()

    @Test
    fun `the latest valid session is restored once, and the root's own call gets that client`() = runTest {
        val client = FakeMatrixClient(sessionId = A_SESSION_ID, sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { "server" })
        val cache = createCache { Result.success(client) }
        val prewarm = SpiralSessionPrewarm(InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value, isTokenValid = true))), cache)
        launch { prewarm.prewarm() }
        runCurrent()
        // The root asks while the early restore still runs
        val rootCall = async { cache.getOrRestore(A_SESSION_ID) }
        advanceUntilIdle()
        assertThat(rootCall.await().getOrNull()).isSameInstanceAs(client)
        assertThat(restores).containsExactly(A_SESSION_ID.value)
    }

    @Test
    fun `a session whose token is no longer valid is left to the root, which signs it out`() = runTest {
        val cache = createCache { error("no restore expected") }
        SpiralSessionPrewarm(InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value, isTokenValid = false))), cache).prewarm()
        assertThat(restores).isEmpty()
    }

    @Test
    fun `nobody signed in, nothing restored`() = runTest {
        val cache = createCache { error("no restore expected") }
        SpiralSessionPrewarm(InMemorySessionStore(), cache).prewarm()
        assertThat(restores).isEmpty()
    }

    @Test
    fun `a failed early restore is no answer, the root's call restores again`() = runTest {
        val client = FakeMatrixClient(sessionId = A_SESSION_ID, sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { "server" })
        var attempt = 0
        val cache = createCache { if (attempt++ == 0) Result.failure(IllegalStateException("network")) else Result.success(client) }
        SpiralSessionPrewarm(InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value, isTokenValid = true))), cache).prewarm()
        assertThat(cache.getOrNull(A_SESSION_ID)).isNull()
        assertThat(cache.getOrRestore(A_SESSION_ID).getOrNull()).isSameInstanceAs(client)
        assertThat(restores).hasSize(2)
    }

    @Test
    fun `of two stored sessions only the latest is restored`() = runTest {
        val client = FakeMatrixClient(sessionId = A_SESSION_ID, sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { "server" })
        val cache = createCache { Result.success(client) }
        val store = InMemorySessionStore(
            listOf(
                aSessionData(sessionId = A_SESSION_ID.value, isTokenValid = true),
                aSessionData(sessionId = A_SESSION_ID_2.value, isTokenValid = true),
            )
        )
        SpiralSessionPrewarm(store, cache).prewarm()
        assertThat(restores).containsExactly(A_SESSION_ID.value)
    }

    @Test
    fun `sessions that can't be read are only logged`() = runTest {
        val cache = createCache { error("no restore expected") }
        val store = object : SessionStore by InMemorySessionStore() {
            override suspend fun getLatestSession(): SessionData? = throw IllegalStateException("database")
        }
        SpiralSessionPrewarm(store, cache).prewarm()
        assertThat(restores).isEmpty()
    }

    @Test
    fun `a restore that throws rather than fails is only logged, and the root's call restores again`() = runTest {
        val client = FakeMatrixClient(sessionId = A_SESSION_ID, sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { "server" })
        var attempt = 0
        val cache = createCache { if (attempt++ == 0) throw IllegalStateException("session files") else Result.success(client) }
        SpiralSessionPrewarm(InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value, isTokenValid = true))), cache).prewarm()
        assertThat(cache.getOrRestore(A_SESSION_ID).getOrNull()).isSameInstanceAs(client)
        assertThat(restores).hasSize(2)
    }

    private fun TestScope.createCache(restore: suspend () -> Result<MatrixClient>): MatrixSessionCache {
        val dispatchers = testCoroutineDispatchers()
        return MatrixSessionCache(
            // A restore takes a while, so that the root's call comes during it
            authenticationService = object : MatrixAuthenticationService by FakeMatrixAuthenticationService() {
                override suspend fun restoreSession(sessionId: SessionId): Result<MatrixClient> {
                    restores += sessionId.value
                    delay(100)
                    return restore()
                }
            },
            syncOrchestratorFactory = object : SyncOrchestrator.Factory {
                override fun create(matrixClient: MatrixClient, sessionCoroutineScope: CoroutineScope) = SyncOrchestrator(
                    matrixClient = matrixClient,
                    sessionCoroutineScope = sessionCoroutineScope,
                    appForegroundStateService = FakeAppForegroundStateService(),
                    networkMonitor = FakeNetworkMonitor(),
                    dispatchers = dispatchers,
                    analyticsService = FakeAnalyticsService(),
                    appClosed = FakeAppClosed(),
                )
            },
            analyticsService = FakeAnalyticsService(),
            appMigrationRunner = FakeAppMigrationRunner(),
            activeRoomsHolder = FakeActiveRoomsHolder(),
            roomLeaveWork = FakeRoomLeaveWork(),
            spiralClientTasks = emptySet(),
        )
    }
}
