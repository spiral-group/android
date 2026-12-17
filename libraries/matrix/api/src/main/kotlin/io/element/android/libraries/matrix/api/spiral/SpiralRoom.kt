/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

import io.element.android.libraries.matrix.api.spiral.events.SpiralRoomEvents
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession

/**
 * What Spiral's SDK fork adds to a room.
 */
interface SpiralRoom {
    val events: SpiralRoomEvents

    /**
     * A new handle on this user's participation in the room's call. It does nothing until joined, two handles share no
     * state, and it outlives the room it came from. The caller closes it.
     */
    suspend fun createRtcSession(): Result<SpiralRtcSession>

    /** The room's member hint, from the SDK's room info. */
    suspend fun memberHint(): Result<SpiralMemberHint>
}
