/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.impl.spiral

import android.content.Intent
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import io.element.android.features.call.impl.notifications.CallNotificationData
import io.element.android.features.spiralcall.impl.registry.IncomingRing

/**
 * What Spiral's ring adds to upstream's notification (K1–K3 § 6.3–6.4): the ring's id in the registry, whether a call is live
 * (the quiet channel), its remaining time, its end on `elapsedRealtime`, which a swipe is compared with, and whether its room
 * is a direct chat.
 */
data class RingSlot(
    val ringId: String,
    val waiting: Boolean,
    val remainingMs: Long,
    val deadlineElapsedMs: Long,
    /** The ring's title is the person in a direct chat, «Room — Person» in a group (W7 § 8.3). */
    val isDm: Boolean,
)

private const val EXTRA_RING_ID = "md.spiral.EXTRA_RING_ID"
private const val EXTRA_RING_DEADLINE = "md.spiral.EXTRA_RING_DEADLINE"

/**
 * The ring's id and deadline go with every intent of its notification, and its own data: request codes are shared by every
 * ring and extras aren't compared, so without it one ring's intent would stand for the next (§ 6.3).
 */
fun RingSlot.putInto(intent: Intent) {
    intent.data = "spiral-ring:$ringId".toUri()
    intent.putExtra(EXTRA_RING_ID, ringId)
    intent.putExtra(EXTRA_RING_DEADLINE, deadlineElapsedMs)
}

fun Intent.ringId(): String? = getStringExtra(EXTRA_RING_ID)

/** The ring's end on `elapsedRealtime`; 0 (long past) when the intent has none. */
fun Intent.ringDeadline(): Long = getLongExtra(EXTRA_RING_DEADLINE, 0L)

fun Intent.callNotificationData(key: String): CallNotificationData? = IntentCompat.getParcelableExtra(this, key, CallNotificationData::class.java)

fun CallNotificationData.toRing() = IncomingRing(
    sessionId = sessionId,
    roomId = roomId,
    eventId = eventId,
    senderId = senderId,
    roomName = roomName,
    senderName = senderName,
    avatarUrl = avatarUrl,
    notificationChannelId = notificationChannelId,
    timestamp = timestamp,
    expirationTimestamp = expirationTimestamp,
    textContent = textContent,
    isVideo = !audioOnly,
)

fun IncomingRing.toNotificationData() = CallNotificationData(
    sessionId = sessionId,
    roomId = roomId,
    eventId = eventId,
    senderId = senderId,
    roomName = roomName,
    senderName = senderName,
    avatarUrl = avatarUrl,
    notificationChannelId = notificationChannelId,
    timestamp = timestamp,
    textContent = textContent,
    expirationTimestamp = expirationTimestamp,
    audioOnly = !isVideo,
)
