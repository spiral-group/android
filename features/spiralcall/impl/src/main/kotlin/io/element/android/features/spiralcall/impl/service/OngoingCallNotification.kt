/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.app.Person
import androidx.core.net.toUri
import dev.zacsweers.metro.Inject
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.libraries.spiral.strings.R as SpiralR

/**
 * The ongoing call's notification (K1–K3 § 6.4): `CallStyle.forOngoingCall` with Hang up, the call's status as text, a
 * chronometer from the first `connected`, a Mute action, and the call's screen as its content. Shown at once
 * (`FOREGROUND_SERVICE_IMMEDIATE`), on the «Ongoing call» channel, which makes no sound.
 */
@Inject
class OngoingCallNotification(
    @ApplicationContext private val context: Context,
) {
    /** The two clocks, a seam for tests: the chronometer's `when` is wall time, a call's start is `elapsedRealtime`. */
    internal var now: () -> Long = System::currentTimeMillis
    internal var elapsedRealtime: () -> Long = SystemClock::elapsedRealtime

    fun build(call: OngoingCall): Notification {
        val person = Person.Builder().setName(call.title).setImportant(true).build()
        val builder = NotificationCompat.Builder(context, SpiralChannels.ONGOING_CALL)
            .setSmallIcon(CommonDrawables.ic_notification)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(person, action(OngoingCallAction.HangUp(call.callId))))
            .setContentText(call.status)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openCall(call.callId))
            .addAction(
                NotificationCompat.Action.Builder(
                    null,
                    context.getString(if (call.isMuted) SpiralR.string.a11y_native_call_unmute_microphone else SpiralR.string.a11y_native_call_mute_microphone),
                    action(OngoingCallAction.ToggleMute(call.callId)),
                ).build()
            )
        val connectedAt = call.connectedAtMs
        if (connectedAt != null) {
            builder.setUsesChronometer(true).setShowWhen(true).setWhen(now() - (elapsedRealtime() - connectedAt))
        } else {
            builder.setShowWhen(false)
        }
        return builder.build()
    }

    /** For a service Android ran after its call ended: it must still call `startForeground` before it stops. */
    fun placeholder(): Notification = NotificationCompat.Builder(context, SpiralChannels.ONGOING_CALL)
        .setSmallIcon(CommonDrawables.ic_notification)
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .build()

    private fun action(action: OngoingCallAction): PendingIntent = context.callActionIntent(action)

    /** The call's screen (K1–K3 § 6.4); each call's intent its own. */
    private fun openCall(callId: String): PendingIntent? {
        val intent = SpiralCallActivity.openIntent(context, callId, followsCall = true).setData("spiral-call-screen:$callId".toUri())
        return PendingIntentCompat.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT, false)
    }
}

/** Hang up or Mute on a call, for its notification and its picture-in-picture window: immutable, to our own receiver only. */
fun Context.callActionIntent(action: OngoingCallAction): PendingIntent {
    val intent = Intent(this, SpiralCallActionReceiver::class.java)
        .setAction(if (action is OngoingCallAction.HangUp) SpiralCallActionReceiver.ACTION_HANG_UP else SpiralCallActionReceiver.ACTION_TOGGLE_MUTE)
        .putExtra(SpiralCallActionReceiver.EXTRA_CALL_ID, action.callId)
        // Extras aren't compared: each call's intents are their own
        .setData("spiral-call:${action.callId}".toUri())
    return requireNotNull(PendingIntentCompat.getBroadcast(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT, false))
}
