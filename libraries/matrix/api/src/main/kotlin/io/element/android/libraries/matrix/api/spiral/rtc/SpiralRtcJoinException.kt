/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

/**
 * Why [SpiralRtcSession.join] failed within the SDK's own bounds: it rang nobody and withdrew a membership it may have published. Any
 * other failure of the join is a [io.element.android.libraries.matrix.api.exception.ClientException].
 */
sealed class SpiralRtcJoinException : Exception() {
    /** A ring couldn't read the room's members to name whom it is for, within the SDK's time. Nothing was sent. */
    class MembersUnavailable : SpiralRtcJoinException()

    /** The join didn't start its ring (or, without one, publish its membership) within the SDK's time. */
    class TimedOut : SpiralRtcJoinException()
}
