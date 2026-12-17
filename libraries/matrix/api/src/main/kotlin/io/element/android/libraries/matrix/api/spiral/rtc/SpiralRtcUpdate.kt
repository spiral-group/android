/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

sealed interface SpiralRtcUpdate {
    /** Everyone in the call, this device too. */
    data class MembershipsChanged(val memberships: List<SpiralRtcMembership>) : SpiralRtcUpdate

    /** From now on this device's media is encrypted with [key]. */
    data class OwnEncryptionKeyChanged(val key: SpiralRtcKey) : SpiralRtcUpdate

    /** A participant shared the key of their media. */
    data class EncryptionKeyReceived(val key: SpiralRtcKey) : SpiralRtcUpdate

    data class Ended(val reason: SpiralRtcLeaveReason) : SpiralRtcUpdate
}

enum class SpiralRtcLeaveReason {
    USER_HUNG_UP,
    ERROR,
}
