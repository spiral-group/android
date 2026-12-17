/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.push.test.FakePushService
import io.element.android.libraries.pushproviders.api.PushProvider
import io.element.android.libraries.pushproviders.test.FakePushProvider
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStore
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStoreFactory
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralpush.impl.FakeSpiralNotificationsAllowed
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralPushStateWatcherTest {
    private val client = FakeMatrixClient(sessionId = A_SESSION_ID)
    private val userPushStore = FakeUserPushStore()
    private val allowed = FakeSpiralNotificationsAllowed()
    private var registers = 0
    private var unregisters = 0
    private var reconciles = 0
    private val foreground = FakeAppForegroundStateService()

    @Test
    fun `a grant registers a session that has no pusher`() = runTest {
        watcher().check()
        assertThat(registers).isEqualTo(1)
        assertThat(unregisters).isEqualTo(0)
        assertThat(reconciles).isEqualTo(1)
    }

    @Test
    fun `a revoke removes the pusher a session has`() = runTest {
        userPushStore.setCurrentRegisteredPushKey("K1")
        allowed.allowed = false
        watcher().check()
        assertThat(unregisters).isEqualTo(1)
        assertThat(registers).isEqualTo(0)
        assertThat(reconciles).isEqualTo(1)
    }

    @Test
    fun `nothing to change still applies the registry's rule, for the channels`() = runTest {
        userPushStore.setCurrentRegisteredPushKey("K1")
        watcher().check()
        assertThat(registers + unregisters).isEqualTo(0)
        assertThat(reconciles).isEqualTo(1)
    }

    @Test
    fun `a session whose client can't be restored is left to its start`() = runTest {
        watcher(liveClient = null).check()
        assertThat(registers + unregisters + reconciles).isEqualTo(0)
    }

    @Test
    fun `a check asked for now runs in the background`() = runTest {
        watcher().checkNow()
        assertThat(reconciles).isEqualTo(0)
        runCurrent()
        assertThat(registers).isEqualTo(1)
        assertThat(reconciles).isEqualTo(1)
    }

    @Test
    fun `it checks at each change of the app's foreground, both ways, from one start`() = runTest {
        val watcher = watcher()
        watcher.start()
        watcher.start()
        runCurrent()
        assertThat(reconciles).isEqualTo(1)
        foreground.givenIsInForeground(false)
        runCurrent()
        foreground.givenIsInForeground(true)
        runCurrent()
        assertThat(reconciles).isEqualTo(3)
    }

    private fun TestScope.watcher(liveClient: MatrixClient? = client): DefaultSpiralPushStateWatcher {
        val provider: PushProvider = FakePushProvider(unregisterWithResult = {
            unregisters++
            Result.success(Unit)
        })
        return DefaultSpiralPushStateWatcher(
            appCoroutineScope = backgroundScope,
            appForegroundStateService = foreground,
            sessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value))),
            matrixClientProvider = FakeMatrixClientProvider(getClient = { liveClient?.let { Result.success(it) } ?: Result.failure(IllegalStateException()) }),
            pushService = FakePushService(
                currentPushProvider = { provider },
                ensurePusherIsRegisteredResult = {
                    registers++
                    Result.success(Unit)
                },
            ),
            userPushStoreFactory = FakeUserPushStoreFactory { userPushStore },
            notificationsAllowed = allowed,
            spiralPushDevices = FakeSpiralPushDevices(reconcileResult = { reconciles++ }),
        )
    }
}
