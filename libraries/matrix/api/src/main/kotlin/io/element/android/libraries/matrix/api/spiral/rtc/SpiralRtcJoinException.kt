/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * Why [SpiralRtcSession.join] failed within the SDK's own bounds: it rang nobody and withdrew a membership it may have published. Any
 * other failure of the join is a [io.element.android.libraries.matrix.api.exception.ClientException].
 */
sealed class SpiralRtcJoinException : Exception() {
    /** A ring couldn't read the room's members to name whom it is for, within the SDK's time. Nothing was sent. */
    class MembersUnavailable : SpiralRtcJoinException()

    /** The join didn't start its ring (or, without one, publish its membership) within the SDK's time. */
    class TimedOut : SpiralRtcJoinException()

    /**
     * Encrypting the ring was refused over a person the user had verified, the one the SDK names (it chooses whom, the same for both
     * apps): [insecureDevices] are their devices they didn't verify, or null when their verified identity was reset. When [userId] is the
     * user's own, it is the own-device case either way. Nobody was rung; set the person aside (`SpiralRoomEvents`) and join again, and the
     * next try names the next person, if any. No message: the ids stay out of the log.
     */
    class RingRefused(
        val userId: UserId,
        val insecureDevices: List<DeviceId>?,
    ) : SpiralRtcJoinException()

    /** The room's key couldn't be shared for the ring, or this device may not encrypt until the user verifies it. Nobody was rung. */
    class RingKeysNotShared : SpiralRtcJoinException()
}
