/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.appnav.session

import com.bumble.appyx.core.state.MutableSavedStateMapImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.test.FakeAppClosed // AGENT-PLATFORM
import io.element.android.features.migration.api.AppMigrationRunner
import io.element.android.features.migration.test.FakeAppMigrationRunner
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.room.RoomLeaveWork
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.auth.FakeMatrixAuthenticationService
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.FakeRoomLeaveWork
import io.element.android.libraries.matrix.ui.spiral.SpiralClientTask
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.appnavstate.api.ActiveRoomsHolder
import io.element.android.services.appnavstate.impl.DefaultActiveRoomsHolder
import io.element.android.services.appnavstate.test.FakeActiveRoomsHolder
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MatrixSessionCacheTest {
    @Test
    fun `test getOrNull`() = runTest {
        val matrixSessionCache = createMatrixSessionCache()
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isNull()
    }

    @Test
    fun `test getSyncOrchestratorOrNull`() = runTest {
        val fakeAuthenticationService = FakeMatrixAuthenticationService()
        val matrixSessionCache = createMatrixSessionCache(fakeAuthenticationService)

        // With no matrix client there is no sync orchestrator
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isNull()
        assertThat(matrixSessionCache.getSyncOrchestrator(A_SESSION_ID)).isNull()

        // But as soon as we receive a client, we can get the sync orchestrator
        val fakeMatrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { A_SESSION_ID.value })
        fakeAuthenticationService.givenMatrixClient(fakeMatrixClient)
        assertThat(matrixSessionCache.getOrRestore(A_SESSION_ID).getOrNull()).isEqualTo(fakeMatrixClient)
        assertThat(matrixSessionCache.getSyncOrchestrator(A_SESSION_ID)).isNotNull()
    }

    @Test
    fun `test getOrRestore`() = runTest {
        val fakeAuthenticationService = FakeMatrixAuthenticationService()
        val matrixSessionCache = createMatrixSessionCache(fakeAuthenticationService)
        val fakeMatrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { A_SESSION_ID.value })
        fakeAuthenticationService.givenMatrixClient(fakeMatrixClient)
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isNull()
        assertThat(matrixSessionCache.getOrRestore(A_SESSION_ID).getOrNull()).isEqualTo(fakeMatrixClient)
        // Do it again to hit the cache
        assertThat(matrixSessionCache.getOrRestore(A_SESSION_ID).getOrNull()).isEqualTo(fakeMatrixClient)
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isEqualTo(fakeMatrixClient)
    }

    @Test
    fun `getOrRestore runs the pending migrations before restoring the client`() = runTest {
        val events = mutableListOf<String>()
        val fakeMatrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { A_SESSION_ID.value })
        val fakeAuthenticationService = FakeMatrixAuthenticationService(
            matrixClientResult = {
                events.add("restore")
                Result.success(fakeMatrixClient)
            }
        )
        val matrixSessionCache = createMatrixSessionCache(
            authenticationService = fakeAuthenticationService,
            appMigrationRunner = FakeAppMigrationRunner(runPendingMigrationsResult = { events.add("migrations") }),
        )

        assertThat(matrixSessionCache.getOrRestore(A_SESSION_ID).getOrNull()).isEqualTo(fakeMatrixClient)

        assertThat(events).containsExactly("migrations", "restore").inOrder()
    }

    @Test
    fun `test remove`() = runTest {
        val fakeAuthenticationService = FakeMatrixAuthenticationService()
        val matrixSessionCache = createMatrixSessionCache(fakeAuthenticationService)
        val fakeMatrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { A_SESSION_ID.value })
        fakeAuthenticationService.givenMatrixClient(fakeMatrixClient)
        assertThat(matrixSessionCache.getOrRestore(A_SESSION_ID).getOrNull()).isEqualTo(fakeMatrixClient)
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isEqualTo(fakeMatrixClient)
        assertThat(matrixSessionCache.matrixClients.value).containsExactly(fakeMatrixClient)
        // Remove
        matrixSessionCache.remove(A_SESSION_ID)
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isNull()
        assertThat(matrixSessionCache.matrixClients.value).isEmpty()
    }

    @Test
    fun `test remove all`() = runTest {
        val fakeAuthenticationService = FakeMatrixAuthenticationService()
        val matrixSessionCache = createMatrixSessionCache(fakeAuthenticationService)
        val fakeMatrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { A_SESSION_ID.value })
        fakeAuthenticationService.givenMatrixClient(fakeMatrixClient)
        assertThat(matrixSessionCache.getOrRestore(A_SESSION_ID).getOrNull()).isEqualTo(fakeMatrixClient)
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isEqualTo(fakeMatrixClient)
        assertThat(matrixSessionCache.matrixClients.value).containsExactly(fakeMatrixClient)
        // Remove all
        matrixSessionCache.removeAll()
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isNull()
        assertThat(matrixSessionCache.matrixClients.value).isEmpty()
    }

    // AGENT-PLATFORM: a push and a worker restore a session with no screen, and what it does by itself starts there too
    @Test
    fun `a client opened without a screen is told to Spiral's tasks, once, and a task that breaks spoils nothing`() = runTest {
        val opened = mutableListOf<MatrixClient>()
        val fakeMatrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { A_SESSION_ID.value })
        val fakeAuthenticationService = FakeMatrixAuthenticationService(matrixClientResult = { Result.success(fakeMatrixClient) })
        val matrixSessionCache = createMatrixSessionCache(
            authenticationService = fakeAuthenticationService,
            spiralClientTasks = setOf(SpiralClientTask { error("broken") }, SpiralClientTask { opened += it }),
        )
        assertThat(opened).isEmpty()
        assertThat(matrixSessionCache.getOrRestore(A_SESSION_ID).getOrNull()).isEqualTo(fakeMatrixClient)
        matrixSessionCache.getOrRestore(A_SESSION_ID)
        assertThat(opened).containsExactly(fakeMatrixClient)
    }

    // AGENT-PLATFORM: a session's held rooms end with it
    @Test
    fun `a signed-out session's held rooms are destroyed, and another session's stay`() = runTest {
        val holder = DefaultActiveRoomsHolder()
        val mine = FakeBaseRoom()
        val theirs = FakeBaseRoom(sessionId = A_SESSION_ID_2)
        holder.addRoom("a chat flow", FakeJoinedRoom(baseRoom = mine))
        holder.addRoom("another account's chat flow", FakeJoinedRoom(baseRoom = theirs))
        val matrixSessionCache = createMatrixSessionCache(activeRoomsHolder = holder)

        // WHEN the session is signed out (or its cache cleared), and the cache lets it go
        matrixSessionCache.remove(A_SESSION_ID)

        // THEN after the next sign-in nothing hands out a room of the dead client: no notification action, no feed share
        assertThat(holder.getActiveRoomMatching(A_SESSION_ID, A_ROOM_ID)).isNull()
        assertThat(holder.getActiveRoom(A_SESSION_ID)).isNull()
        mine.assertDestroyed()
        assertThat(holder.getActiveRoomMatching(A_SESSION_ID_2, A_ROOM_ID)).isNotNull()
    }

    // AGENT-PLATFORM: the same, when every session goes
    @Test
    fun `removing every session destroys their held rooms`() = runTest {
        val fakeAuthenticationService = FakeMatrixAuthenticationService()
        val holder = DefaultActiveRoomsHolder()
        val matrixSessionCache = createMatrixSessionCache(fakeAuthenticationService, activeRoomsHolder = holder)
        fakeAuthenticationService.givenMatrixClient(FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { "domain" }))
        matrixSessionCache.getOrRestore(A_SESSION_ID)
        val mine = FakeBaseRoom()
        holder.addRoom("a chat flow", FakeJoinedRoom(baseRoom = mine))

        matrixSessionCache.removeAll()

        assertThat(holder.getActiveRoom(A_SESSION_ID)).isNull()
        mine.assertDestroyed()
    }

    // AGENT-PLATFORM: a chat left while a share sends into it is no longer held; its room waits in RoomLeaveWork, and goes with the session
    @Test
    fun `a session that ends lets its left rooms go at once, also when every session goes`() = runTest {
        val leaveWork = FakeRoomLeaveWork()
        val fakeAuthenticationService = FakeMatrixAuthenticationService()
        val matrixSessionCache = createMatrixSessionCache(fakeAuthenticationService, roomLeaveWork = leaveWork)
        matrixSessionCache.remove(A_SESSION_ID)
        assertThat(leaveWork.sessionsEnded).containsExactly(A_SESSION_ID)
        fakeAuthenticationService.givenMatrixClient(FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { "domain" }))
        matrixSessionCache.getOrRestore(A_SESSION_ID)
        matrixSessionCache.removeAll()
        assertThat(leaveWork.sessionsEnded).containsExactly(A_SESSION_ID, A_SESSION_ID).inOrder()
    }

    @Test
    fun `test save and restore`() = runTest {
        val fakeAuthenticationService = FakeMatrixAuthenticationService()
        val matrixSessionCache = createMatrixSessionCache(fakeAuthenticationService)
        val fakeMatrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope, userIdServerNameLambda = { A_SESSION_ID.value })
        fakeAuthenticationService.givenMatrixClient(fakeMatrixClient)
        matrixSessionCache.getOrRestore(A_SESSION_ID)
        val savedStateMap = MutableSavedStateMapImpl { true }
        matrixSessionCache.saveIntoSavedState(savedStateMap)
        assertThat(savedStateMap.size).isEqualTo(1)
        // Test Restore with non-empty map
        matrixSessionCache.restoreWithSavedState(savedStateMap)
        // Empty the map
        matrixSessionCache.removeAll()
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isNull()
        // Restore again
        matrixSessionCache.restoreWithSavedState(savedStateMap)
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isEqualTo(fakeMatrixClient)
    }

    @Test
    fun `test AuthenticationService listenToNewMatrixClients emits a Client value and we save it`() = runTest {
        val fakeAuthenticationService = FakeMatrixAuthenticationService()
        val matrixSessionCache = createMatrixSessionCache(fakeAuthenticationService, createSyncOrchestratorFactory())
        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isNull()

        val loginSucceeded = fakeAuthenticationService.login("user", "pass")

        assertThat(loginSucceeded.isSuccess).isTrue()

        runCurrent()

        assertThat(matrixSessionCache.getOrNull(A_SESSION_ID)).isNotNull()
    }

    private fun TestScope.createMatrixSessionCache(
        authenticationService: FakeMatrixAuthenticationService = FakeMatrixAuthenticationService(),
        syncOrchestratorFactory: SyncOrchestrator.Factory = createSyncOrchestratorFactory(),
        analyticsService: FakeAnalyticsService = FakeAnalyticsService(),
        appMigrationRunner: AppMigrationRunner = FakeAppMigrationRunner(),
        activeRoomsHolder: ActiveRoomsHolder = FakeActiveRoomsHolder(), // AGENT-PLATFORM: a session's held rooms end with it
        roomLeaveWork: RoomLeaveWork = FakeRoomLeaveWork(), // AGENT-PLATFORM: and its left rooms
        spiralClientTasks: Set<SpiralClientTask> = emptySet(), // AGENT-PLATFORM
    ) = MatrixSessionCache(
        authenticationService = authenticationService,
        syncOrchestratorFactory = syncOrchestratorFactory,
        analyticsService = analyticsService,
        appMigrationRunner = appMigrationRunner,
        activeRoomsHolder = activeRoomsHolder, // AGENT-PLATFORM: the same
        roomLeaveWork = roomLeaveWork, // AGENT-PLATFORM: the same
        spiralClientTasks = spiralClientTasks, // AGENT-PLATFORM
    )

    private fun TestScope.createSyncOrchestratorFactory(): SyncOrchestrator.Factory {
        val dispatchers = testCoroutineDispatchers()

        return object : SyncOrchestrator.Factory {
            override fun create(
                matrixClient: MatrixClient,
                sessionCoroutineScope: CoroutineScope,
            ): SyncOrchestrator {
                return SyncOrchestrator(
                    matrixClient = matrixClient,
                    sessionCoroutineScope = sessionCoroutineScope,
                    appForegroundStateService = FakeAppForegroundStateService(),
                    networkMonitor = FakeNetworkMonitor(),
                    dispatchers = dispatchers,
                    analyticsService = FakeAnalyticsService(),
                    appClosed = FakeAppClosed(), // AGENT-PLATFORM
                )
            }
        }
    }
}
