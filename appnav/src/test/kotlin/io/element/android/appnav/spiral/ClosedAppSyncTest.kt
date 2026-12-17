/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.appnav.session.SyncOrchestrator
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.sync.FakeSyncService
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** A closed app doesn't sync, so nothing it would learn is shown (age-signal-check.md § 13). */
@OptIn(ExperimentalCoroutinesApi::class)
class ClosedAppSyncTest {
    private val calls = mutableListOf<String>()
    private val appClosed = FakeAppClosed()
    private val foreground = FakeAppForegroundStateService(initialForegroundValue = true)

    @Test
    fun `a running sync stops when the app closes, and runs again when it opens`() = runTest {
        start(SyncState.Idle)
        assertThat(calls).containsExactly("start")
        appClosed.close()
        advanceTimeBy(4.seconds)
        assertThat(calls).containsExactly("start", "stop").inOrder()
        advanceTimeBy(60.seconds)
        assertThat(calls).hasSize(2)
        appClosed.open()
        advanceTimeBy(1.seconds)
        assertThat(calls).containsExactly("start", "stop", "start").inOrder()
    }

    @Test
    fun `a session restored in a closed app starts no sync until it opens`() = runTest {
        appClosed.close()
        start(SyncState.Idle)
        advanceTimeBy(60.seconds)
        assertThat(calls).isEmpty()
        appClosed.open()
        advanceTimeBy(1.seconds)
        assertThat(calls).containsExactly("start")
    }

    @Test
    fun `the sync that a sign-in of the closed app started stops`() = runTest {
        appClosed.close()
        start(SyncState.Running)
        advanceTimeBy(4.seconds)
        assertThat(calls).containsExactly("stop")
    }

    @Test
    fun `a call that is on keeps its sync to its end`() = runTest {
        start(SyncState.Idle)
        foreground.updateIsInCallState(true)
        appClosed.close()
        advanceTimeBy(60.seconds)
        assertThat(calls).containsExactly("start")
        foreground.updateIsInCallState(false)
        advanceTimeBy(4.seconds)
        assertThat(calls).containsExactly("start", "stop").inOrder()
    }

    @Test
    fun `an account's page in a closed app has a sync until it is left`() = runTest {
        appClosed.close()
        start(SyncState.Idle)
        appClosed.isAccountOpen.value = true
        advanceTimeBy(60.seconds)
        assertThat(calls).containsExactly("start")
        appClosed.isAccountOpen.value = false
        advanceTimeBy(4.seconds)
        assertThat(calls).containsExactly("start", "stop").inOrder()
    }

    private fun TestScope.start(initialState: SyncState) {
        val syncService = FakeSyncService(initialSyncState = initialState)
        syncService.startSyncLambda = {
            calls += "start"
            backgroundScope.launch { syncService.emitSyncState(SyncState.Running) }
            Result.success(Unit)
        }
        syncService.stopSyncLambda = {
            calls += "stop"
            backgroundScope.launch { syncService.emitSyncState(SyncState.Idle) }
            Result.success(Unit)
        }
        SyncOrchestrator(
            matrixClient = FakeMatrixClient(syncService = syncService),
            sessionCoroutineScope = backgroundScope,
            appForegroundStateService = foreground,
            networkMonitor = FakeNetworkMonitor(),
            dispatchers = testCoroutineDispatchers(),
            analyticsService = FakeAnalyticsService(),
            appClosed = appClosed,
        ).start()
        advanceTimeBy(1.seconds)
    }
}
