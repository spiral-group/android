/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.exception.NotificationResolverException
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.notification.NotificationData
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.timeline.item.event.EventType
import io.element.android.libraries.push.impl.R
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableRingingCallEvent
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.toolbox.api.strings.StringProvider
import timber.log.Timber

/**
 * Helper to resolve a valid [NotifiableEvent] from a [NotificationData].
 */
interface CallNotificationEventResolver {
    /**
     * Resolve a call notification event from a notification data depending on whether it should be a ringing one or not.
     * @param sessionId the current session id
     * @param notificationData the notification data
     * @param forceNotify `true` to force the notification to be non-ringing, `false` to use the default behaviour. Default is `false`.
     * AGENT-PLATFORM: `true` says too that a ring is over: nothing is asked or waited for.
     * @param duringCall AGENT-PLATFORM: a missed ring while another Spiral call was live says so (W7 § 8.3).
     * @param landedAt AGENT-PLATFORM: when the push came to this phone, on its clock; null when that isn't known.
     * @return a [NotifiableEvent] if the notification data is a call notification, null otherwise
     */
    suspend fun resolveEvent(
        sessionId: SessionId,
        notificationData: NotificationData,
        forceNotify: Boolean = false,
        duringCall: Boolean = false, // AGENT-PLATFORM
        landedAt: Long? = null, // AGENT-PLATFORM
    ): Result<NotifiableEvent>
}

@ContributesBinding(AppScope::class)
class DefaultCallNotificationEventResolver(
    private val stringProvider: StringProvider,
    private val spiralPushedRings: SpiralPushedRings, // AGENT-PLATFORM: in place of the app's state and the client, which it reads
) : CallNotificationEventResolver {
    override suspend fun resolveEvent(
        sessionId: SessionId,
        notificationData: NotificationData,
        forceNotify: Boolean,
        duringCall: Boolean, // AGENT-PLATFORM
        landedAt: Long?, // AGENT-PLATFORM
    ): Result<NotifiableEvent> = runCatchingExceptions {
        val content = notificationData.content as? NotificationContent.MessageLike.RtcNotification
            ?: throw NotificationResolverException.UnknownError("content is not a call notify")

        // AGENT-PLATFORM: whether a ring rings is Rust's to say, as on iPhone, not the room's flag (SpiralPushedRings, Android 1.0.1)
        val ring = if (content.type == RtcNotificationType.RING) {
            spiralPushedRings.read(sessionId, notificationData, content, isOver = forceNotify, landedAt = landedAt)
        } else {
            null
        }

        notificationData.run {
            if (ring == SpiralPushedRing.RINGS) { // AGENT-PLATFORM
                Timber.d("Ringing call notification intent ${content.callIntent} in room $roomId")
                NotifiableRingingCallEvent(
                    sessionId = sessionId,
                    roomId = roomId,
                    eventId = eventId,
                    roomName = roomDisplayName,
                    editedEventId = null,
                    canBeReplaced = true,
                    timestamp = this.timestamp,
                    isRedacted = false,
                    isUpdated = false,
                    description = if (content.callIntent ==
                        CallIntent.AUDIO) {
                            stringProvider.getString(R.string.notification_incoming_audio_call)
                        } else {
                            stringProvider.getString(
                        R.string.notification_incoming_call
                    )
                        },
                    senderDisambiguatedDisplayName = getDisambiguatedDisplayName(content.senderId),
                    roomAvatarUrl = roomAvatarUrl,
                    rtcNotificationType = content.type,
                    callIntent = content.callIntent,
                    senderId = content.senderId,
                    senderAvatarUrl = senderAvatarUrl,
                    expirationTimestamp = content.expirationTimestampMillis,
                )
            } else {
                Timber.d("Event $eventId is call notify but should not ring: $ring, notify: ${content.type}") // AGENT-PLATFORM
                // Create a simple message notification event
                buildNotifiableMessageEvent(
                    sessionId = sessionId,
                    senderId = content.senderId,
                    roomId = roomId,
                    eventId = eventId,
                    // AGENT-PLATFORM: a ring I answered on another device is no news: silent (W7 § 8.2.7)
                    noisy = ring != SpiralPushedRing.ANSWERED_ELSEWHERE,
                    timestamp = this.timestamp,
                    senderDisambiguatedDisplayName = getDisambiguatedDisplayName(content.senderId),
                    body = if (content.type == RtcNotificationType.RING && duringCall) {
                        // AGENT-PLATFORM: missed while another Spiral call was live (W7 § 8.3)
                        stringProvider.getString(SpiralStrings.notification_missed_call_while_in_call)
                    } else if (content.type == RtcNotificationType.RING) {
                        // AGENT-PLATFORM: a ring that rings no more was missed (W1 § 3.3, K1-K3 § 6.3 row 7)
                        stringProvider.getString(SpiralStrings.notification_missed_call)
                    } else if (content.callIntent == CallIntent.VIDEO) {
                        stringProvider.getString(R.string.notification_incoming_call)
                    } else {
                        stringProvider.getString(R.string.notification_incoming_audio_call)
                    },
                    roomName = roomDisplayName,
                    roomIsDm = isDm,
                    canSendMessage = canSendMessage,
                    roomAvatarPath = roomAvatarUrl,
                    senderAvatarPath = senderAvatarUrl,
                    type = EventType.RTC_NOTIFICATION,
                )
            }
        }
    }
}
