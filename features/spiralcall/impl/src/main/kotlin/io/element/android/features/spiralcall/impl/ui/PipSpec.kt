/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.annotation.RequiresApi
import io.element.android.features.spiralcall.impl.service.OngoingCallAction
import io.element.android.features.spiralcall.impl.service.callActionIntent
import io.element.android.libraries.designsystem.icons.CompoundDrawables
import io.element.android.libraries.spiral.strings.R as SpiralR

/**
 * What picture-in-picture is for the call on screen (K1–K3 § 6.7, W7 § 9). [isAllowed]: the call has a picture, the peer's or
 * our camera's, and isn't over; only then does the screen go to PiP on leaving the app. [stage]: where the picture is, in the
 * window, once measured: the window's shape and the animation start from it.
 */
data class PipSpec(
    val isAllowed: Boolean,
    val callId: String?,
    val isMuted: Boolean,
    val stage: Rect?,
) {
    /** The window's shape as width to height: the stage's, 9:16 before it is measured. */
    val aspect: Pair<Int, Int> get() = pipAspect(stage?.width() ?: 0, stage?.height() ?: 0)
}

/** Whether the screen may go to PiP: while video is live, the peer's or our own, and the call isn't over (W7 § 9). */
fun CallScreenState.canPip(): Boolean = isVideoLive

/**
 * A stage's shape, kept inside what Android takes (1:2.39 to 2.39:1, refused with an exception outside it; a hair inside, so a
 * float's rounding never lands outside); 9:16 when the stage has no size yet.
 */
fun pipAspect(width: Int, height: Int): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 9 to 16
    val ratio = width.toDouble() / height
    return when {
        ratio > MAX_PIP_RATIO -> PIP_RATIO_LONG to PIP_RATIO_SHORT
        ratio < 1 / MAX_PIP_RATIO -> PIP_RATIO_SHORT to PIP_RATIO_LONG
        else -> width to height
    }
}

/** 2.38:1, a hair inside Android's 2.39:1. */
private const val PIP_RATIO_LONG = 238
private const val PIP_RATIO_SHORT = 100
private const val MAX_PIP_RATIO = PIP_RATIO_LONG.toDouble() / PIP_RATIO_SHORT

/** Android's parameters for [spec]: the shape, where the picture is, auto-enter on 12+, and the two actions: mute and hang up. */
@RequiresApi(Build.VERSION_CODES.O)
fun Context.pipParams(spec: PipSpec): PictureInPictureParams {
    val (width, height) = spec.aspect
    val builder = PictureInPictureParams.Builder()
        .setAspectRatio(Rational(width, height))
        .setActions(spec.callId?.let { pipActions(it, spec.isMuted) }.orEmpty())
    spec.stage?.let(builder::setSourceRectHint)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setAutoEnterEnabled(spec.isAllowed)
    return builder.build()
}

@RequiresApi(Build.VERSION_CODES.O)
private fun Context.pipActions(callId: String, isMuted: Boolean): List<RemoteAction> {
    val mute = getString(if (isMuted) SpiralR.string.a11y_native_call_unmute_microphone else SpiralR.string.a11y_native_call_mute_microphone)
    val hangUp = getString(SpiralR.string.a11y_native_call_end)
    return listOf(
        remoteAction(
            icon = if (isMuted) CompoundDrawables.ic_compound_mic_off_solid else CompoundDrawables.ic_compound_mic_on_solid,
            label = mute,
            intent = callActionIntent(OngoingCallAction.ToggleMute(callId)),
        ),
        remoteAction(icon = CompoundDrawables.ic_compound_end_call, label = hangUp, intent = callActionIntent(OngoingCallAction.HangUp(callId))),
    )
}

@RequiresApi(Build.VERSION_CODES.O)
private fun Context.remoteAction(icon: Int, label: String, intent: PendingIntent) =
    RemoteAction(Icon.createWithResource(this, icon), label, label, intent)
