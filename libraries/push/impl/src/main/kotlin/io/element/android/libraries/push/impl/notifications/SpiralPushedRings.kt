/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications

import dev.zacsweers.metro.Inject
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.notification.NotificationData
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.api.spiral.rtc.isOtherDeviceOfMineInCall
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What becomes of a ring whose push came. */
enum class SpiralPushedRing {
    RINGS,
    MISSED,

    /** Another device of this account is in its call: nothing rings, and what is said is silent. */
    ANSWERED_ELSEWHERE,
}

/**
 * Whether a pushed ring rings here. Rust says where it stands (`Room::spiral_ring_state`, both apps' one rule), as on iPhone
 * (`SpiralRingCheck`): a live call rings and one that is over is missed, both at once; one that hasn't reached this device yet, or can't
 * be read, is asked again at every update of the room for [PATIENCE], and then rings: the call registry's own watch ends the ring when the
 * call turns out to be over. Two things are the app's: a call answered on another device of mine doesn't ring, whatever its state, and
 * where Rust can't tell, a push that waited here past its ring's time is missed.
 */
@Inject
class SpiralPushedRings(
    private val clientProvider: MatrixClientProvider,
    private val appForegroundStateService: AppForegroundStateService,
    private val clock: SystemClock,
) {
    /**
     * @param sessionId the account the push came to.
     * @param data the pushed ring.
     * @param ring its content.
     * @param isOver the ring is known to be over (its missed call is being said): only whose it was is read, with no wait.
     * @param landedAt when its push came to this phone, on the phone's clock; null when that isn't known.
     */
    suspend fun read(
        sessionId: SessionId,
        data: NotificationData,
        ring: NotificationContent.MessageLike.RtcNotification,
        isOver: Boolean,
        landedAt: Long?,
    ): SpiralPushedRing {
        val client = clientProvider.getOrRestore(sessionId).getOrNull() ?: return SpiralPushedRing.MISSED
        val lasts = ring.expirationTimestampMillis - data.timestamp
        if (isOver || lasts <= 0) return client.overRing(data.roomId)
        // The sync is held on for the wait; every hold taken is let go once, a cancelled wait's too
        appForegroundStateService.updateIsSyncingNotificationEvent(true)
        return try {
            client.askedRing(data.roomId, SpiralRtcRing(ring.senderId, data.timestamp, data.eventId), isPast = hasWaited(lasts, landedAt))
        } finally {
            appForegroundStateService.updateIsSyncingNotificationEvent(false)
        }
    }

    /**
     * Whether the push has waited here longer than its ring [lasts], by its event's two server times (no network, and the work tried again
     * later). The phone's clock is only compared with itself, never with a server's (W7 § 8.2.1), so how long the push took to come isn't
     * known.
     */
    private fun hasWaited(lasts: Long, landedAt: Long?): Boolean {
        val waitedHere = landedAt?.let { clock.epochMillis() - it } ?: 0
        return waitedHere.coerceAtLeast(0) >= lasts
    }

    private suspend fun MatrixClient.askedRing(roomId: RoomId, ring: SpiralRtcRing, isPast: Boolean): SpiralPushedRing {
        var room: BaseRoom? = null
        try {
            val state = withTimeoutOrNull(PATIENCE) {
                // A room this device doesn't know yet has nothing to ask: it rings on the event's own time (W1 § 3.3)
                runCatchingExceptions { getRoom(roomId)?.also { room = it }?.decidedState(ring) }.getOrNull()
            }
            Timber.d("The pushed ring's call: %s", state ?: "not here yet")
            return when {
                room?.isAnsweredElsewhere(deviceId, isLive = state == SpiralRingState.LIVE) == true -> SpiralPushedRing.ANSWERED_ELSEWHERE
                // A group's call that still goes on rings late too, as on iPhone
                state == SpiralRingState.LIVE -> SpiralPushedRing.RINGS
                state == SpiralRingState.ENDED || isPast -> SpiralPushedRing.MISSED
                else -> SpiralPushedRing.RINGS
            }
        } finally {
            room?.close()
        }
    }

    private suspend fun MatrixClient.overRing(roomId: RoomId): SpiralPushedRing {
        // A room this device doesn't know is looked for until the whole room list has come
        val room = withTimeoutOrNull(KNOWN_ROOM_WAIT) { runCatchingExceptions { getRoom(roomId) }.getOrNull() }
        val isMine = room?.use { it.isAnsweredElsewhere(deviceId, isLive = false) } == true
        return if (isMine) SpiralPushedRing.ANSWERED_ELSEWHERE else SpiralPushedRing.MISSED
    }
}

/** Where Rust places [ring], once it can tell: asked now and at every update of the room. A read that fails is one that can't tell. */
private suspend fun BaseRoom.decidedState(ring: SpiralRtcRing): SpiralRingState? = spiral.roomInfoUpdates
    .onStart { emit(Unit) }
    .mapNotNull {
        spiral.ringState(ring)
            .onFailure { Timber.w("The pushed ring's state couldn't be read: %s", it.javaClass.simpleName) }
            .getOrNull()
    }
    .firstOrNull { it != SpiralRingState.NOT_SYNCED_YET }

/**
 * Whether another device of mine is in the room's call, by the call's memberships with their devices: this device's own membership, still
 * there after its call, is no answer elsewhere, nor is a read that failed (ANDROID-PLAN K3).
 */
private suspend fun BaseRoom.isAnsweredElsewhere(ownDeviceId: DeviceId, isLive: Boolean): Boolean = runCatchingExceptions {
    // The update Rust just answered from comes to the room's info a moment later
    if (isLive) withTimeoutOrNull(INFO_WAIT) { roomInfoFlow.first { it.hasRoomCall } }
    sessionId in info().activeRoomCallParticipants && isOtherDeviceOfMineInCall(ownDeviceId) == true
}.getOrDefault(false)

/** How long a ring's call may take to reach this device before it rings all the same (iOS's 5 s), its room looked up included. */
private val PATIENCE = 5.seconds

/** How long a missed call's room may take to open: one this device knows is there at once. */
private val KNOWN_ROOM_WAIT = 1.seconds

/** How long the room's info may take to show a call Rust already counts. */
private val INFO_WAIT = 500.milliseconds
