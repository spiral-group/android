/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.impl.spiral

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.call.api.CallData
import io.element.android.features.call.api.ElementCallEntryPoint
import io.element.android.features.call.impl.notifications.CallNotificationData
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.ui.CallStarts
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * Spiral's calls behind upstream's entry point (W7 § 10.1): a call starts on Spiral's call screen, which asks for the
 * microphone and starts the foreground service while visible (K1–K3 § 6.5), after the question when it would end the call the person is in
 * ([CallStarts]); a ring goes to the registry.
 */
@ContributesBinding(AppScope::class)
class SpiralElementCallEntryPoint(
    @ApplicationContext private val context: Context,
    private val registry: CallRegistry,
    private val callStarts: CallStarts,
) : ElementCallEntryPoint {
    override fun startCall(callData: CallData) {
        val media = if (callData.isAudioCall) CallMedia.AUDIO else CallMedia.VIDEO
        context.startActivity(callStarts.intent(context, callData.sessionId, callData.roomId, media))
    }

    override suspend fun handleIncomingCall(
        callData: CallData,
        eventId: EventId,
        senderId: UserId,
        roomName: String?,
        senderName: String?,
        avatarUrl: String?,
        timestamp: Long,
        expirationTimestamp: Long,
        notificationChannelId: String,
        textContent: String?,
    ) {
        registry.ring(
            CallNotificationData(
                sessionId = callData.sessionId,
                roomId = callData.roomId,
                eventId = eventId,
                senderId = senderId,
                roomName = roomName,
                senderName = senderName,
                avatarUrl = avatarUrl,
                notificationChannelId = notificationChannelId,
                timestamp = timestamp,
                textContent = textContent,
                expirationTimestamp = expirationTimestamp,
                audioOnly = callData.isAudioCall,
            ).toRing()
        )
    }
}
