/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.ui.CallAlert
import io.element.android.features.spiralcall.impl.ui.CallMembers
import io.element.android.features.spiralcall.impl.ui.EndNotice
import io.element.android.features.spiralcall.impl.ui.MemberProfile
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.features.spiralcall.impl.ui.text
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralpush.api.MissedCallChannel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

/**
 * A ring refused while Spiral is in the background (D9, operator 2026-12-21): Android starts no screen from there, so instead of the
 * call ending silently a notification says «Call failed» and the call screen's reason line. Its tap opens the call screen on that
 * end, which shows the same alert, «Call anyway» included, as a refusal in front does.
 *
 * One per call, keyed by the call's room: it goes when tapped, when it is dismissed, or when the person starts another call there.
 * It is posted where Element posts a missed call ([MissedCallChannel], Messages): a banner with its sound, so the person in another app
 * sees it; no new channel, whose name would be a new string. Without the permission to notify nothing is posted.
 */
@SingleIn(AppScope::class)
@Inject
class RefusedCallNotification(
    @ApplicationContext private val context: Context,
    private val notificationManager: NotificationManagerCompat,
    private val members: CallMembers,
    private val channel: MissedCallChannel,
) {
    /** Each room's latest ask: a notification whose group names were still read when a new call there began is not posted. */
    private val asks = mutableMapOf<String, Any>()

    /** Posts call [call]'s end, which waits for the person (a refused ring, keys not shared); nothing for any other end. */
    @SuppressLint("MissingPermission") // canNotify() reads it right before, under the same lock
    suspend fun show(call: CallSnapshot) {
        val tag = tagOf(call.sessionId, call.roomId)
        val ask = Any()
        synchronized(this) { asks[tag] = ask }
        val notice = notice(call)
        val notification = notice?.let {
            val text = it.text()
            NotificationCompat.Builder(context, channel.id())
                .setSmallIcon(CommonDrawables.ic_notification)
                .setContentTitle(context.getString(SpiralStrings.screen_native_call_error_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setAutoCancel(true)
                .setContentIntent(openEnd(it))
                .build()
        }
        synchronized(this) {
            // Another call started in the room while a group's names were read: this end is no longer the room's
            if (asks[tag] !== ask) return
            asks.remove(tag)
            if (notification == null || !canNotify()) return
            runCatchingExceptions { notificationManager.notify(tag, NOTIFICATION_ID, notification) }
                .onFailure { Timber.w("The refused call's notification couldn't be shown: %s", it.javaClass.simpleName) }
        }
    }

    /** The person starts another call in the room: its refused call's notification, if any, goes. */
    fun clear(sessionId: SessionId, roomId: RoomId) {
        val tag = tagOf(sessionId, roomId)
        synchronized(this) {
            asks.remove(tag)
            runCatchingExceptions { notificationManager.cancel(tag, NOTIFICATION_ID) }
        }
    }

    /**
     * Account [sessionId] was signed out or removed: its notices go, also those an earlier process posted, read from the system. They
     * aren't in Element's group of the account, whose summary stays while anything else of that group shows.
     */
    fun clearAll(sessionId: SessionId) {
        val prefix = tagOf(sessionId, roomId = null)
        synchronized(this) {
            asks.keys.removeAll { it.startsWith(prefix) }
            runCatchingExceptions {
                notificationManager.activeNotifications
                    .filter { it.id == NOTIFICATION_ID && it.tag?.startsWith(prefix) == true }
                    .forEach { notificationManager.cancel(it.tag, it.id) }
            }
                .onFailure { Timber.w("The refused calls' notifications couldn't be read: %s", it.javaClass.simpleName) }
        }
    }

    /** The end as the call screen would show it, which the notification carries whole; null for an end that is no refusal. */
    private suspend fun notice(call: CallSnapshot): EndNotice? {
        val refused = call.state.ringRefusal?.userId?.value?.takeIf { call.scope == CallScope.GROUP }
        return EndNotice.of(call, if (refused != null) profiles(call, refused) else emptyMap())
    }

    /** A group's names, as the screen reads them: the one asked for, bounded, so a room that never opens still says the end. */
    private suspend fun profiles(call: CallSnapshot, userId: String): Map<String, MemberProfile> =
        withTimeoutOrNull(NAMES_BOUND) {
            members.profiles(call.sessionId, call.roomId).first { it[userId]?.displayName != null }
        } ?: emptyMap()

    /** The alert's line under its title, as the call screen says it. */
    private fun EndNotice.text(): String = when (val alert = alert) {
        is CallAlert.RingRefused -> when (alert.reason) {
            CallAlert.RingRefused.Reason.OWN_DEVICE -> context.getString(alert.reason.text())
            else -> context.getString(alert.reason.text(), alert.name)
        }
        is CallAlert.Failed -> context.getString(alert.failure.text())
        // A notice holds only these two (EndNotice.of)
        else -> ""
    }

    /** On Android 13+ the person may have said no to notifications: the call then ends silently, as before (no prompt from here). */
    private fun canNotify(): Boolean = notificationManager.areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /**
     * The call screen on that end, by the call's id as the registry's showEnd opens it, carrying the end whole: a tap after the process
     * died, or after later ends pushed it out of the registry, still shows the alert (D9). An explicit intent, immutable.
     */
    private fun openEnd(notice: EndNotice): PendingIntent? {
        val intent = notice.putInto(SpiralCallActivity.openIntent(context, notice.callId)).setData("spiral-call-end:${notice.callId}".toUri())
        return PendingIntentCompat.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT, false)
    }

    companion object {
        /** The notification's id; its tag is its room's. */
        const val NOTIFICATION_ID = 1

        private val NAMES_BOUND = 2.seconds

        /** `|` is in no Matrix id, so one account's prefix never matches another's. */
        fun tagOf(sessionId: SessionId, roomId: RoomId?) = "spiral-call-end|${sessionId.value}|${roomId?.value.orEmpty()}"
    }
}
