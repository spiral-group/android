/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.lockscreen.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.lockscreen.api.LockScreenLockState
import io.element.android.features.lockscreen.impl.biometric.FakeBiometricAuthenticatorManager
import io.element.android.features.lockscreen.impl.di.LockScreenConfigBindingContainer
import io.element.android.features.lockscreen.impl.pin.createDefaultPinCodeManager
import io.element.android.features.lockscreen.impl.pin.storage.InMemoryLockScreenStore
import io.element.android.libraries.core.spiral.SpiralPickerTrip
import io.element.android.libraries.cryptography.test.SimpleSecretKeyRepository
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * N9 (the operator, 2026-12-07, «Не блокувати для своїх пікерів»): with Spiral's grace period of
 * zero a real leave locks at once, but a trip to a picker the app launched doesn't.
 */
class SpiralPickerTripLockTest {
    private val foreground = FakeAppForegroundStateService()

    @Before
    @After
    fun noTrip() {
        SpiralPickerTrip.end()
        SpiralPickerTrip.clock = { System.nanoTime() / 1_000_000 }
    }

    @Test
    fun `a trip to a picker the app launched doesn't lock`() = runTest {
        val service = lockService()
        SpiralPickerTrip.begin()
        foreground.givenIsInForeground(false)
        advanceTimeBy(30.seconds)
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Unlocked)
        foreground.givenIsInForeground(true)
        runCurrent()
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Unlocked)
    }

    @Test
    fun `a plain trip to the background locks at once`() = runTest {
        val service = lockService()
        foreground.givenIsInForeground(false)
        runCurrent()
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Locked)
    }

    @Test
    fun `the picker's result or cancel ends the exemption`() = runTest {
        val service = lockService()
        SpiralPickerTrip.begin()
        // The picker answered (a photo, or the person cancelled) before the app went away again.
        SpiralPickerTrip.end()
        foreground.givenIsInForeground(false)
        runCurrent()
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Locked)
    }

    @Test
    fun `a second trip to the background after the picker locks at once`() = runTest {
        val service = lockService()
        SpiralPickerTrip.begin()
        foreground.givenIsInForeground(false)
        advanceTimeBy(10.seconds)
        foreground.givenIsInForeground(true)
        runCurrent()
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Unlocked)
        // No result came back (the picker's process died, say): the return itself ends the trip.
        foreground.givenIsInForeground(false)
        runCurrent()
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Locked)
    }

    @Test
    fun `Home from the photo picker's half sheet, which never stopped the app, locks at once`() = runTest {
        val service = lockService()
        // Android 13+ shows the photo picker as a sheet over the app: the launch sends nothing to the background
        SpiralPickerTrip.begin()
        advanceTimeBy(10.seconds)
        foreground.givenIsInForeground(false)
        runCurrent()
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Locked)
    }

    @Test
    fun `a trip left open by an answer that was dropped gives the next Home no grace`() = runTest {
        val service = lockService()
        // The launcher's screen left before the picker answered: its answer went nowhere, and the trip stayed open
        SpiralPickerTrip.begin()
        advanceTimeBy(2.minutes)
        foreground.givenIsInForeground(false)
        runCurrent()
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Locked)
    }

    @Test
    fun `a picker trip that never comes back still locks after the limit`() = runTest {
        val service = lockService()
        SpiralPickerTrip.begin()
        foreground.givenIsInForeground(false)
        advanceTimeBy(SpiralPickerTrip.LIMIT - 1.seconds)
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Unlocked)
        advanceTimeBy(2.seconds)
        assertThat(service.lockState.value).isEqualTo(LockScreenLockState.Locked)
    }

    /** Spiral's real lock config (grace zero), the PIN set after the start, the app in front. */
    private suspend fun TestScope.lockService(): DefaultLockScreenService {
        SpiralPickerTrip.clock = { testScheduler.currentTime }
        val store = InMemoryLockScreenStore()
        val pins = createDefaultPinCodeManager(lockScreenStore = store, secretKeyRepository = SimpleSecretKeyRepository())
        val service = DefaultLockScreenService(
            lockScreenConfig = LockScreenConfigBindingContainer.providesLockScreenConfig(),
            lockScreenStore = store,
            pinCodeManager = pins,
            coroutineScope = backgroundScope,
            sessionObserver = FakeSessionObserver(),
            appForegroundStateService = foreground,
            biometricAuthenticatorManager = FakeBiometricAuthenticatorManager(),
        )
        // The start's own lock check runs with no PIN yet, then the person sets one
        runCurrent()
        pins.createPinCode("1234")
        runCurrent()
        return service
    }
}
