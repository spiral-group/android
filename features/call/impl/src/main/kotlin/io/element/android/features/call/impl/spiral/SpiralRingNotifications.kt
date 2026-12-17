/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.impl.spiral

import android.annotation.SuppressLint
import androidx.core.app.NotificationManagerCompat
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.call.impl.notifications.RingingCallNotificationCreator
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.impl.registry.IncomingRing
import io.element.android.features.spiralcall.impl.registry.RingPresenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrixmedia.api.ImageLoaderHolder
import io.element.android.libraries.push.api.notifications.ForegroundServiceType
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import timber.log.Timber

/**
 * Draws Spiral's ring on upstream's notification (K1–K3 § 6.4): one ringing slot, so one notification id, upstream's; the
 * ring whose notification it is now is remembered, so a late clear of an earlier ring never takes the next one down.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SpiralRingNotifications(
    private val creator: RingingCallNotificationCreator,
    private val notificationManager: NotificationManagerCompat,
    private val matrixClientProvider: MatrixClientProvider,
    private val imageLoaderHolder: ImageLoaderHolder,
) : RingPresenter {
    private var shownId: String? = null

    @SuppressLint("MissingPermission")
    override suspend fun show(call: CallRef, ring: IncomingRing, waiting: Boolean, remainingMs: Long, deadlineElapsedMs: Long) {
        val client = matrixClientProvider.getOrRestore(ring.sessionId).getOrNull()
        client?.let { setUpCoil(it) }
        val isDm = client?.getRoom(ring.roomId)?.use { it.roomInfoFlow.value.isDm } ?: false
        val notification = creator.createNotification(
            sessionId = ring.sessionId,
            roomId = ring.roomId,
            eventId = ring.eventId,
            senderId = ring.senderId,
            roomName = ring.roomName,
            senderDisplayName = ring.senderName ?: ring.senderId.value,
            roomAvatarUrl = ring.avatarUrl,
            notificationChannelId = ring.notificationChannelId,
            timestamp = ring.timestamp,
            expirationTimestamp = ring.expirationTimestamp,
            textContent = ring.textContent,
            audioOnly = !ring.isVideo,
            slot = RingSlot(call.id, waiting, remainingMs, deadlineElapsedMs, isDm),
        ) ?: return
        synchronized(this) {
            runCatchingExceptions { notificationManager.notify(NOTIFICATION_ID, notification) }
                .onSuccess { shownId = call.id }
                .onFailure { Timber.e("The ring's notification could not be shown: %s", it.javaClass.simpleName) }
        }
    }

    override fun clear(id: String) = synchronized(this) {
        if (shownId != id) return@synchronized
        shownId = null
        notificationManager.cancel(NOTIFICATION_ID)
    }

    override fun clearAny() = synchronized(this) {
        shownId = null
        notificationManager.cancel(NOTIFICATION_ID)
    }

    /** The incoming-call screen draws the caller's avatar with Coil's singleton loader (upstream's `setUpCoil`, kept). */
    @OptIn(DelicateCoilApi::class)
    private fun setUpCoil(client: MatrixClient) {
        SingletonImageLoader.setUnsafe(imageLoaderHolder.get(client))
    }

    companion object {
        val NOTIFICATION_ID = NotificationIdProvider.getForegroundServiceNotificationId(ForegroundServiceType.INCOMING_CALL)
    }
}
