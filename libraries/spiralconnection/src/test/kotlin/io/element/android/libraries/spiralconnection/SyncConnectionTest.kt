/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralconnection

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.libraries.matrix.api.roomlist.RoomListService.SyncIndicator
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.sync.FakeSyncService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/**
 * «Connecting…» in the room header and the chats' title (operator, 2026-12-12, as on iOS): while the SDK's sync indicator is on
 * (its own 1 s delay counts), or the server has been out of reach for 1 s; at once when a screen opens out of reach; gone at once
 * when sync is live again; never by default.
 *
 * What the real services report: `RustSyncService.syncState` starts as Idle and stays there until the SyncOrchestrator starts the
 * sync, which it never does without a network; a stopped sync (the app in the background) is Idle too; `isOnline` is false only
 * for Offline. So with no network the sync alone can't tell, and the network monitor's Disconnected is what says it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncConnectionTest {
    private val syncService = FakeSyncService(SyncState.Running)
    private val roomListService = FakeRoomListService()
    private val networkMonitor = FakeNetworkMonitor()
    private val connection = SyncConnection(syncService, roomListService, networkMonitor)

    @Test
    fun `a cold start without a network says connecting at once, though the sync never started`() = runTest {
        // Airplane mode at launch: the orchestrator leaves the sync Idle, which by itself is «online»
        val coldStart = SyncConnection(FakeSyncService(SyncState.Idle), FakeRoomListService(), FakeNetworkMonitor(NetworkStatus.Disconnected))
        assertThat(coldStart.isConnectingNow()).isTrue()
        coldStart.isConnecting().test {
            assertThat(awaitItem()).isTrue()
            advanceTimeBy(UNREACHABLE_GRACE * 5)
            runCurrent()
            expectNoEvents()
        }
    }

    @Test
    fun `back from the background without a network says connecting at once`() = runTest {
        // The sync was stopped in the background (Idle) and the network went while the app was away
        val stopped = FakeSyncService(SyncState.Idle)
        val network = FakeNetworkMonitor(NetworkStatus.Disconnected)
        val back = SyncConnection(stopped, FakeRoomListService(), network)
        assertThat(back.isConnectingNow()).isTrue()
        back.isConnecting().test {
            assertThat(awaitItem()).isTrue()
        }
    }

    @Test
    fun `a screen kept through the background says connecting once the network went, and stops when it is back`() = runTest {
        connection.isConnecting().test {
            assertThat(awaitItem()).isFalse()
            syncService.emitSyncState(SyncState.Idle)
            networkMonitor.connectivity.value = NetworkStatus.Disconnected
            advanceTimeBy(UNREACHABLE_GRACE)
            runCurrent()
            assertThat(awaitItem()).isTrue()
            networkMonitor.connectivity.value = NetworkStatus.Connected
            runCurrent()
            assertThat(awaitItem()).isFalse()
        }
    }

    @Test
    fun `a pause in the background with a network shows nothing`() = runTest {
        connection.isConnecting().test {
            assertThat(awaitItem()).isFalse()
            // The orchestrator stops the sync when the app leaves: Idle, network fine
            syncService.emitSyncState(SyncState.Idle)
            advanceTimeBy(UNREACHABLE_GRACE * 5)
            runCurrent()
            expectNoEvents()
        }
        val paused = SyncConnection(FakeSyncService(SyncState.Idle), FakeRoomListService(), FakeNetworkMonitor(NetworkStatus.Connected))
        assertThat(paused.isConnectingNow()).isFalse()
    }

    @Test
    fun `a screen opened with sync live is not connecting`() = runTest {
        assertThat(connection.isConnectingNow()).isFalse()
        connection.isConnecting().test {
            assertThat(awaitItem()).isFalse()
            advanceTimeBy(UNREACHABLE_GRACE * 5)
            expectNoEvents()
        }
    }

    @Test
    fun `a screen opened while the sync is still idle is not connecting`() = runTest {
        val idle = SyncConnection(FakeSyncService(SyncState.Idle), roomListService, networkMonitor)
        assertThat(idle.isConnectingNow()).isFalse()
        idle.isConnecting().test {
            assertThat(awaitItem()).isFalse()
        }
    }

    @Test
    fun `a screen opened without a network says connecting at once`() = runTest {
        networkMonitor.connectivity.value = NetworkStatus.Disconnected
        assertThat(connection.isConnectingNow()).isTrue()
        connection.isConnecting().test {
            assertThat(awaitItem()).isTrue()
        }
    }

    @Test
    fun `a screen opened while the sync is offline says connecting at once`() = runTest {
        val offline = SyncConnection(FakeSyncService(SyncState.Offline), roomListService, networkMonitor)
        assertThat(offline.isConnectingNow()).isTrue()
        offline.isConnecting().test {
            assertThat(awaitItem()).isTrue()
        }
    }

    @Test
    fun `a screen opened while the sync indicator is on says connecting at once`() = runTest {
        roomListService.postSyncIndicator(SyncIndicator.Show)
        assertThat(connection.isConnectingNow()).isTrue()
        connection.isConnecting().test {
            assertThat(awaitItem()).isTrue()
        }
    }

    @Test
    fun `the network dropping while the sync still runs says connecting after one second, not before`() = runTest {
        connection.isConnecting().test {
            assertThat(awaitItem()).isFalse()
            networkMonitor.connectivity.value = NetworkStatus.Disconnected
            advanceTimeBy(UNREACHABLE_GRACE - 1.milliseconds)
            runCurrent()
            expectNoEvents()
            advanceTimeBy(1.milliseconds)
            runCurrent()
            assertThat(awaitItem()).isTrue()
        }
    }

    @Test
    fun `the sync going offline says connecting after one second`() = runTest {
        connection.isConnecting().test {
            assertThat(awaitItem()).isFalse()
            syncService.emitSyncState(SyncState.Offline)
            advanceTimeBy(UNREACHABLE_GRACE - 1.milliseconds)
            runCurrent()
            expectNoEvents()
            advanceTimeBy(1.milliseconds)
            runCurrent()
            assertThat(awaitItem()).isTrue()
        }
    }

    @Test
    fun `the sync indicator says connecting as soon as the SDK shows it, its own delay is the wait`() = runTest {
        connection.isConnecting().test {
            assertThat(awaitItem()).isFalse()
            roomListService.postSyncIndicator(SyncIndicator.Show)
            runCurrent()
            assertThat(awaitItem()).isTrue()
        }
    }

    @Test
    fun `connecting goes at once when the sync is live again`() = runTest {
        networkMonitor.connectivity.value = NetworkStatus.Disconnected
        syncService.emitSyncState(SyncState.Offline)
        roomListService.postSyncIndicator(SyncIndicator.Show)
        connection.isConnecting().test {
            assertThat(awaitItem()).isTrue()
            networkMonitor.connectivity.value = NetworkStatus.Connected
            syncService.emitSyncState(SyncState.Running)
            roomListService.postSyncIndicator(SyncIndicator.Hide)
            runCurrent()
            assertThat(awaitItem()).isFalse()
        }
    }

    @Test
    fun `a network that comes back within a second never shows connecting`() = runTest {
        connection.isConnecting().test {
            assertThat(awaitItem()).isFalse()
            repeat(3) {
                networkMonitor.connectivity.value = NetworkStatus.Disconnected
                advanceTimeBy(UNREACHABLE_GRACE / 2)
                networkMonitor.connectivity.value = NetworkStatus.Connected
                advanceTimeBy(UNREACHABLE_GRACE / 2)
            }
            advanceTimeBy(UNREACHABLE_GRACE * 5)
            runCurrent()
            expectNoEvents()
        }
    }

    @Test
    fun `a sync that toggles offline within a second never shows connecting`() = runTest {
        connection.isConnecting().test {
            assertThat(awaitItem()).isFalse()
            syncService.emitSyncState(SyncState.Offline)
            advanceTimeBy(UNREACHABLE_GRACE - 100.milliseconds)
            syncService.emitSyncState(SyncState.Running)
            advanceTimeBy(UNREACHABLE_GRACE * 5)
            runCurrent()
            expectNoEvents()
        }
    }
}
