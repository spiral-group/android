/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.spiral.SpiralMemberHint
import io.element.android.libraries.matrix.api.spiral.SpiralRoom
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.matrix.impl.room.member.RoomMemberMapper
import io.element.android.libraries.matrix.impl.spiral.events.RustSpiralRoomEvents
import io.element.android.libraries.matrix.impl.spiral.rtc.RustSpiralRtcSession
import io.element.android.libraries.matrix.impl.util.mxCallbackFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.MembershipState
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomInfo
import org.matrix.rustcomponents.sdk.RoomInfoListener
import org.matrix.rustcomponents.sdk.SpiralDirectSendException as RustSpiralDirectSendException
import org.matrix.rustcomponents.sdk.SpiralRingState as RustSpiralRingState

class RustSpiralRoom(
    internal val room: Room,
    private val dispatcher: CoroutineDispatcher,
) : SpiralRoom {
    override val events = RustSpiralRoomEvents(room, dispatcher)

    // Its own subscription, not Element's `roomInfoFlow`: that one holds the mapped info, and drops an update equal to the last
    override val roomInfoUpdates: Flow<Unit> = mxCallbackFlow {
        room.subscribeToRoomInfoUpdates(
            object : RoomInfoListener {
                override fun call(roomInfo: RoomInfo) {
                    trySend(Unit)
                }
            }
        ).also { trySend(Unit) }
    }
        // A reader reads the latest state on a tick: ticks it hasn't taken yet are one
        .conflate()
        .flowOn(dispatcher)

    override suspend fun createRtcSession(): Result<SpiralRtcSession> {
        var session: SpiralRtcSession? = null
        return try {
            withContext(dispatcher) {
                runCatchingExceptions {
                    RustSpiralRtcSession(room.matrixRtcSession(), dispatcher).also { session = it }
                }.mapFailure { it.mapClientException() }
            }
        } catch (e: CancellationException) {
            // Created, but the caller will never have it
            session?.close()
            throw e
        }
    }

    override suspend fun memberHint(): Result<SpiralMemberHint> = withContext(dispatcher) {
        runCatchingExceptions {
            val info = room.roomInfo()
            SpiralMemberHint(serviceMembers = info.serviceMembers, activeServiceMembersCount = info.activeServiceMembersCount.toLong())
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun membershipOf(userId: UserId): Result<RoomMembershipState?> = withContext(dispatcher) {
        runCatchingExceptions {
            room.member(userId.value).membership.takeUnless { it is MembershipState.Custom }?.let(RoomMemberMapper::mapMembership)
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun ringState(ring: SpiralRtcRing): Result<SpiralRingState> = withContext(dispatcher) {
        runCatchingExceptions {
            // A server time before 1970 is no ring's: refused at the ring, never sent to Rust as a huge unsigned one
            require(ring.timestamp >= 0) { "A ring's timestamp is negative" }
            when (room.spiralRingState(ring.callerId.value, ring.timestamp.toULong(), ring.eventId.value)) {
                RustSpiralRingState.LIVE -> SpiralRingState.LIVE
                RustSpiralRingState.ENDED -> SpiralRingState.ENDED
                RustSpiralRingState.NOT_SYNCED_YET -> SpiralRingState.NOT_SYNCED_YET
            }
        }
    }

    override suspend fun declineCall(ringEventId: EventId): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions { room.spiralDeclineCall(ringEventId.value) }.mapFailure { it.toDirectSendException() }
    }
}

/** The SDK's refusal as ours, without its text: it names users and devices. Anything else the SDK throws is final. */
internal fun Throwable.toDirectSendException(): SpiralDirectSendException = when (this) {
    is SpiralDirectSendException -> this
    is RustSpiralDirectSendException.InsecureDevices -> SpiralDirectSendException.InsecureDevices(
        userDeviceMap.entries.associate { (userId, deviceIds) -> UserId(userId) to deviceIds.map(::DeviceId) },
    )
    is RustSpiralDirectSendException.IdentityViolations -> SpiralDirectSendException.IdentityViolations(users.map(::UserId))
    is RustSpiralDirectSendException.CrossVerificationRequired -> SpiralDirectSendException.CrossVerificationRequired()
    is RustSpiralDirectSendException.Transient -> SpiralDirectSendException.Transient()
    else -> SpiralDirectSendException.Failed()
}
