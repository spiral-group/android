/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import androidx.activity.ComponentActivity
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.features.lockscreen.api.LockScreenLockState
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeOutcome
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Robolectric

@OptIn(ExperimentalCoroutinesApi::class)
class AgeCheckStartupHookTest : RobolectricTest() {
    @Test
    fun `behind the app's PIN nothing is asked, and unlocked once per process`() = runTest {
        val store = FakeAgeStore()
        val lockScreen = FakeLockScreenService()
        val hook = AgeCheckStartupHook(
            ageCheck = DefaultAgeCheck(
                rule = FakeSpiralAgeRule { SpiralAgeOutcome(SpiralAgeDecision.Allow, null, requestAge = false) },
                recordStore = InMemoryAgeRecordStore(),
                stores = setOf(store),
                overrides = emptySet(),
                sessionStore = InMemorySessionStore(initialList = listOf(aSessionData())),
                systemClock = FakeSystemClock(),
            ),
            effects = AppClosedEffects(FakeAppClosed(), mockk(relaxed = true), { }, backgroundScope),
            lockScreenService = lockScreen,
            appCoroutineScope = backgroundScope,
        )
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        hook.onAppStartup(activity.get())
        activity.start().resume()
        runCurrent()
        assertThat(store.lawCalls).isEqualTo(0)

        lockScreen.setLockState(LockScreenLockState.Unlocked)
        activity.pause().resume()
        runCurrent()
        assertThat(store.lawCalls).isEqualTo(1)

        activity.pause().resume()
        // The activity made anew, as by a change of the system's language
        val another = Robolectric.buildActivity(ComponentActivity::class.java).create()
        hook.onAppStartup(another.get())
        another.start().resume()
        runCurrent()
        assertThat(store.lawCalls).isEqualTo(1)
    }
}
