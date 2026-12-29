/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.events.SpiralRoomEvents
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import kotlinx.coroutines.flow.Flow

/**
 * What Spiral's SDK fork adds to a room.
 */
interface SpiralRoom {
    val events: SpiralRoomEvents

    /**
     * A tick on every room-info update the SDK sends while collected, an equal one too: Element's `roomInfoFlow` holds the mapped info,
     * so an update that maps to the same value never reaches it. A reader of the room's stored state reads again on each tick; the first
     * one comes as soon as the updates are followed, so one between an earlier read and this isn't lost.
     */
    val roomInfoUpdates: Flow<Unit>

    /**
     * A new handle on this user's participation in the room's call. It does nothing until joined, two handles share no
     * state, and it outlives the room it came from. The caller closes it.
     */
    suspend fun createRtcSession(): Result<SpiralRtcSession>

    /** The room's member hint, from the SDK's room info. */
    suspend fun memberHint(): Result<SpiralMemberHint>

    /**
     * How [userId] stands to the room, as the SDK knows it: null for a membership that is none of Matrix's own. Element's `RoomMember` takes
     * such a one for «left».
     */
    suspend fun membershipOf(userId: UserId): Result<RoomMembershipState?>

    /**
     * Where [ring] stands, as Rust decides it from the room's stored state (`Room::spiral_ring_state`, both apps' one rule). Ask again
     * on the room's updates. A failure says nothing about the ring.
     */
    suspend fun ringState(ring: SpiralRtcRing): Result<SpiralRingState>

    /**
     * Sends the decline of the ring [ringEventId] (MSC4310) at once, past the room's send queue; Rust bounds it at 20 s. Fails with a
     * [SpiralDirectSendException]: only [SpiralDirectSendException.Transient] is worth another try, while the ring still rings.
     */
    suspend fun declineCall(ringEventId: EventId): Result<Unit>
}
