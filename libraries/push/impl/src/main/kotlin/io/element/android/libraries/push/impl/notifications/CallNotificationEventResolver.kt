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
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.exception.NotificationResolverException
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.notification.NotificationData
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.spiral.rtc.isOtherDeviceOfMineInCall
import io.element.android.libraries.matrix.api.timeline.item.event.EventType
import io.element.android.libraries.push.impl.R
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableRingingCallEvent
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.toolbox.api.strings.StringProvider
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

/**
 * Helper to resolve a valid [NotifiableEvent] from a [NotificationData].
 */
interface CallNotificationEventResolver {
    /**
     * Resolve a call notification event from a notification data depending on whether it should be a ringing one or not.
     * @param sessionId the current session id
     * @param notificationData the notification data
     * @param forceNotify `true` to force the notification to be non-ringing, `false` to use the default behaviour. Default is `false`.
     * @param duringCall AGENT-PLATFORM: a missed ring while another Spiral call was live says so (W7 § 8.3).
     * @return a [NotifiableEvent] if the notification data is a call notification, null otherwise
     */
    suspend fun resolveEvent(
        sessionId: SessionId,
        notificationData: NotificationData,
        forceNotify: Boolean = false,
        duringCall: Boolean = false, // AGENT-PLATFORM
    ): Result<NotifiableEvent>
}

@ContributesBinding(AppScope::class)
class DefaultCallNotificationEventResolver(
    private val stringProvider: StringProvider,
    private val appForegroundStateService: AppForegroundStateService,
    private val clientProvider: MatrixClientProvider,
) : CallNotificationEventResolver {
    override suspend fun resolveEvent(
        sessionId: SessionId,
        notificationData: NotificationData,
        forceNotify: Boolean,
        duringCall: Boolean, // AGENT-PLATFORM
    ): Result<NotifiableEvent> = runCatchingExceptions {
        val content = notificationData.content as? NotificationContent.MessageLike.RtcNotification
            ?: throw NotificationResolverException.UnknownError("content is not a call notify")

        // AGENT-PLATFORM: the registry alone writes hasRingingCall (K1-K3 § 6.3 row 6); the wait below keeps sync on with its own
        // flag, saved and given back the same way, which SyncOrchestrator reads too
        val previousSyncingStatus = appForegroundStateService.isSyncingNotificationEvent.value
        // AGENT-PLATFORM: whether the ring's call still runs, and whether I am in it (answered on another device)
        val roomCall = runCatchingExceptions {
            if (content.type == RtcNotificationType.RING) {
                appForegroundStateService.updateIsSyncingNotificationEvent(true) // AGENT-PLATFORM

                val client = clientProvider.getOrRestore(
                    sessionId
                ).getOrNull() ?: throw NotificationResolverException.UnknownError("Session $sessionId not found")
                // AGENT-PLATFORM: a room this device doesn't know yet rings on the event's own time (W1 § 3.3, K1-K3 § 6.3 row 7):
                // the registry ends the ring when the call turns out to be over
                val room = client.getRoom(notificationData.roomId) ?: return@runCatchingExceptions RingRoomCall(isActive = true, isMine = false)
                // Give a few seconds for the room info flow to catch up with the sync, if needed - this is usually instant
                // AGENT-PLATFORM: 5 s, as iOS
                room.use {
                    val info = withTimeoutOrNull(RING_ROOM_WAIT) { it.roomInfoFlow.firstOrNull { info -> info.hasRoomCall } } ?: it.roomInfoFlow.value
                    RingRoomCall(
                        isActive = info.hasRoomCall,
                        // AGENT-PLATFORM: «mine» is another device of mine, by the call's memberships with their devices: this device's
                        // own membership, still there after its call, is no answer elsewhere, nor is a read that failed (ANDROID-PLAN K3)
                        isMine = sessionId in info.activeRoomCallParticipants && it.isOtherDeviceOfMineInCall(client.deviceId) == true,
                    )
                }
            } else {
                // If the call notification is not of ringing type, we don't need to check if the call is active
                RingRoomCall(isActive = false, isMine = false)
            }
        }.getOrDefault(RingRoomCall(isActive = false, isMine = false))
        // We no longer need the sync service to be active because of a call notification.
        if (content.type == RtcNotificationType.RING) appForegroundStateService.updateIsSyncingNotificationEvent(previousSyncingStatus) // AGENT-PLATFORM
        val isRoomCallActive = roomCall.isActive

        notificationData.run {
            // AGENT-PLATFORM: a ring already answered on another device of mine doesn't ring here (K1-K3 § 6.3)
            val ringsHere = isRoomCallActive && !roomCall.isMine
            if (content.type == RtcNotificationType.RING && ringsHere && !forceNotify) { // AGENT-PLATFORM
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
                Timber.d("Event $eventId is call notify but should not ring: $isRoomCallActive, notify: ${content.type}")
                // Create a simple message notification event
                buildNotifiableMessageEvent(
                    sessionId = sessionId,
                    senderId = content.senderId,
                    roomId = roomId,
                    eventId = eventId,
                    // AGENT-PLATFORM: a ring I answered on another device is no news: silent (W7 § 8.2.7)
                    noisy = !(content.type == RtcNotificationType.RING && roomCall.isMine),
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
                    roomAvatarPath = roomAvatarUrl,
                    senderAvatarPath = senderAvatarUrl,
                    type = EventType.RTC_NOTIFICATION,
                )
            }
        }
    }
}

/** AGENT-PLATFORM: what a ring's room said: its call runs; this user is in it (another device answered). */
private data class RingRoomCall(val isActive: Boolean, val isMine: Boolean)

/** AGENT-PLATFORM: how long a ring's room may take to show its call (iOS's 5 s). */
private val RING_ROOM_WAIT = 5.seconds
