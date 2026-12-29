/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager
import androidx.core.content.getSystemService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.libraries.di.annotations.ApplicationContext

/**
 * The screen goes dark while something is at the phone's proximity sensor, and comes back when it goes away: the cheek neither lights
 * the screen nor presses anything. Android does it all and keeps the phone from locking meanwhile; a phone without the sensor does nothing.
 */
interface EarScreen {
    /** From now on. */
    fun watch()

    /** No more. A screen dark at the ear stays so until the phone is taken away from it. Safe when not watching. */
    fun stop()
}

/**
 * Whether the call in use is one the person listens to with the phone at the ear, as Android's own phone app has it: its sound is in the
 * earpiece, from the dialling to the end, and nobody's video is live. Not a ring nobody answered, nor a call held here, nor one
 * under a phone call: that is the phone app's to watch.
 *
 * It is the call's, not its screen's: a call left for a chat is lifted to the ear just the same, and the cheek would press the chat.
 * The sensor darkens only the display: the app stays in front, so nothing locks and no camera pauses.
 */
internal fun isCallAtEar(slots: Slots, calls: Map<String, CallSnapshot>, routes: AudioRoutes, isPhoneCallActive: Boolean): Boolean {
    if (routes.selected != AudioRoute.Earpiece || isPhoneCallActive) return false
    val call = slots.active?.takeUnless { it.id in slots.ending }?.let { calls[it.id] }?.state ?: return false
    val isVideoLive = call.isCameraEnabled || call.derived?.hasActiveVideo == true
    return !call.isOver && call.state != CallState.ON_HOLD && call.state != CallState.ENDED && !isVideoLive
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultEarScreen(@ApplicationContext context: Context) : EarScreen {
    private val lock = context.getSystemService<PowerManager>()
        ?.takeIf { it.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) }
        ?.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "${context.packageName}:SpiralCallEarScreen")
        ?.apply { setReferenceCounted(false) }

    // As long as the call: it keeps nothing awake by itself, and a time limit would light the screen at the cheek
    @SuppressLint("WakelockTimeout")
    override fun watch() {
        lock?.acquire()
    }

    override fun stop() {
        if (lock?.isHeld == true) lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
    }
}
