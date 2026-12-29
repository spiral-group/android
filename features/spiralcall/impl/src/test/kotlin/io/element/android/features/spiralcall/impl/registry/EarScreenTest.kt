/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import android.content.Context
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowPowerManager

/** When a call has the phone's sensor turn the screen off at the ear, with the registry's own calls. */
@RunWith(AndroidJUnit4::class)
class EarScreenTest {
    @Test
    fun `a call in the earpiece watches the ear from its dialling, before anybody answers`() = runTest {
        val r = Registry(this)
        r.audio.routes.value = EARPIECE
        assertThat(r.earScreen.asked).doesNotContain(true)
        val id = dial(r)
        assertThat(r.registry.calls.value.getValue(id).state.state).isNotEqualTo(CallState.CONNECTED)
        assertThat(r.earScreen.isWatching).isTrue()
    }

    @Test
    fun `a ring nobody answered doesn't, its answer does`() = runTest {
        val r = Registry(this)
        r.audio.routes.value = EARPIECE
        r.registry.ring(aRing(eventId = "\$first", room = ROOM))
        runCurrent()
        assertThat(r.earScreen.isWatching).isFalse()
        val id = r.ringingId!!
        async { r.registry.answer(id) }.also { runCurrent() }.await()
        runCurrent()
        assertThat(r.earScreen.isWatching).isTrue()
    }

    @Test
    fun `the speaker, a headset and no route yet stop it, the earpiece brings it back`() = runTest {
        val r = Registry(this)
        r.audio.routes.value = EARPIECE
        dial(r)
        val headset = AudioRoute.External(7, "Buds", AudioRoute.External.Kind.BLUETOOTH)
        for (other in listOf(AudioRoute.Speaker, headset, null)) {
            r.audio.routes.value = AudioRoutes(selected = other)
            runCurrent()
            assertThat(r.earScreen.isWatching).isFalse()
            r.audio.routes.value = EARPIECE
            runCurrent()
            assertThat(r.earScreen.isWatching).isTrue()
        }
    }

    @Test
    fun `leaving the call's screen changes nothing, the ear is the call's`() = runTest {
        val r = Registry(this)
        r.audio.routes.value = EARPIECE
        r.registry.callScreenStarted()
        r.registry.callScreenShown(true)
        dial(r)
        r.earScreen.asked.clear()
        r.registry.callScreenShown(false)
        r.registry.callScreenStopped(isRecreating = false)
        runCurrent()
        assertThat(r.earScreen.asked).isEmpty()
        assertThat(r.earScreen.isWatching).isTrue()
    }

    @Test
    fun `a phone call is the phone app's to watch, ours still dialling too, and ours is watched again after it`() = runTest {
        val r = Registry(this)
        r.audio.routes.value = EARPIECE
        dial(r)
        r.audio.isPhoneCallActive.value = true
        runCurrent()
        assertThat(r.earScreen.isWatching).isFalse()
        r.audio.isPhoneCallActive.value = false
        runCurrent()
        assertThat(r.earScreen.isWatching).isTrue()
    }

    @Test
    fun `the call over, it stops at once, whatever the route still says`() = runTest {
        val r = Registry(this)
        r.audio.routes.value = EARPIECE
        val id = dial(r)
        assertThat(r.earScreen.isWatching).isTrue()
        r.registry.session(id)!!.hangUp()
        runCurrent()
        assertThat(r.earScreen.isWatching).isFalse()
        advanceTimeBy(5_000)
        assertThat(r.earScreen.isWatching).isFalse()
    }

    @Test
    fun `anybody's live video keeps the screen lit, and its end turns the sensor on again`() = runTest {
        val r = Registry(this)
        r.audio.routes.value = EARPIECE
        val id = dial(r)
        val slots = r.registry.slots.value
        val calls = r.registry.calls.value
        fun atEar(change: (CallSnapshot) -> CallSnapshot) = isCallAtEar(slots, calls + (id to change(calls.getValue(id))), EARPIECE, isPhoneCallActive = false)
        assertThat(atEar { it }).isTrue()
        assertThat(atEar { it.copy(state = it.state.copy(isCameraEnabled = true)) }).isFalse()
        val derived = calls.getValue(id).state.derived!!
        assertThat(atEar { it.copy(state = it.state.copy(derived = derived.copy(hasActiveVideo = true))) }).isFalse()
        assertThat(atEar { it.copy(state = it.state.copy(derived = derived.copy(hasActiveVideo = false))) }).isTrue()
    }

    @Test
    fun `a call held or stopping is at nobody's ear`() = runTest {
        val r = Registry(this)
        r.audio.routes.value = EARPIECE
        val id = dial(r)
        val slots = r.registry.slots.value
        val calls = r.registry.calls.value
        val held = calls.getValue(id).let { it.copy(state = it.state.copy(state = CallState.ON_HOLD)) }
        assertThat(isCallAtEar(slots, calls, EARPIECE, isPhoneCallActive = false)).isTrue()
        assertThat(isCallAtEar(slots, mapOf(id to held), EARPIECE, isPhoneCallActive = false)).isFalse()
        assertThat(isCallAtEar(slots.copy(ending = setOf(id)), calls, EARPIECE, isPhoneCallActive = false)).isFalse()
        assertThat(isCallAtEar(slots, emptyMap(), EARPIECE, isPhoneCallActive = false)).isFalse()
    }

    // region Android's lock

    @Test
    @Config(shadows = [LockRecorder::class, LockRecorder.Lock::class])
    fun `the lock is the proximity one, and lets go only away from the ear`() {
        shadowOf(powerManager).setIsWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, true)
        LockRecorder.reset()
        val screen = DefaultEarScreen(context)
        assertThat(LockRecorder.levels).containsExactly(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)
        val lock = ShadowPowerManager.getLatestWakeLock()
        screen.stop()
        assertThat(LockRecorder.releases).isEmpty()
        screen.watch()
        screen.watch()
        assertThat(lock.isHeld).isTrue()
        screen.stop()
        screen.stop()
        assertThat(lock.isHeld).isFalse()
        assertThat(LockRecorder.releases).containsExactly(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
    }

    @Test
    fun `a phone without the sensor asks for no lock`() {
        ShadowPowerManager.reset()
        shadowOf(powerManager).setIsWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, false)
        val screen = DefaultEarScreen(context)
        screen.watch()
        screen.stop()
        assertThat(ShadowPowerManager.getLatestWakeLock()).isNull()
    }

    // endregion

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val powerManager get() = context.getSystemService(PowerManager::class.java)

    private suspend fun TestScope.dial(r: Registry, room: RoomId = ROOM): String {
        val start = async { r.registry.start("dialled", A_SESSION_ID, room, CallMedia.AUDIO) }
        runCurrent()
        val id = (start.await() as CallStart.Started).id
        runCurrent()
        return id
    }

    private companion object {
        val EARPIECE = AudioRoutes(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Earpiece)
    }
}

/** Robolectric's power manager forgets which lock was asked for and how it was let go: this one keeps both. */
@Implements(PowerManager::class)
class LockRecorder : ShadowPowerManager() {
    @Implementation
    override fun newWakeLock(flags: Int, tag: String): PowerManager.WakeLock {
        levels += flags
        return super.newWakeLock(flags, tag)
    }

    @Implements(PowerManager.WakeLock::class)
    class Lock : ShadowWakeLock() {
        @Implementation
        override fun release(flags: Int) {
            releases += flags
            super.release(flags)
        }
    }

    companion object {
        val levels = mutableListOf<Int>()
        val releases = mutableListOf<Int>()

        fun reset() {
            levels.clear()
            releases.clear()
        }
    }
}
