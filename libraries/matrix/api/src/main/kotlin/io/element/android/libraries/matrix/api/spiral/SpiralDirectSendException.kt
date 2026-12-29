/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * Why a direct send (a call's decline, a poll's vote or its end) was not sent (the SDK's `SpiralDirectSendError`). Nothing of it is in the
 * room's send queue.
 * No case keeps the SDK's error or its text: they name users and devices, and logs mailed to support must not ([logDescription]).
 */
sealed class SpiralDirectSendException(message: String) : Exception(message) {
    /** A verified user, or this one, has devices they didn't sign. */
    class InsecureDevices(val devices: Map<UserId, List<DeviceId>>) : SpiralDirectSendException("A verified user has devices they did not sign")

    /** A user this device had verified has a new identity. */
    class IdentityViolations(val userIds: List<UserId>) : SpiralDirectSendException("A verified user has a new identity")

    /** This device is not cross-signed. */
    class CrossVerificationRequired : SpiralDirectSendException("This device is not verified")

    /** Not sent for a reason that may pass (no network, a timeout, 5xx, 408, 429, the SDK's 20 s bound): worth another try while it matters. */
    class Transient : SpiralDirectSendException("Not sent, for a reason that may pass")

    /** Not sent, and the same send won't do better. */
    class Failed : SpiralDirectSendException("Not sent, and sending again won't help")

    /** For a log: the failure's kind, and how many users and devices it names; never who. */
    val logDescription: String
        get() = when (this) {
            is InsecureDevices -> "InsecureDevices(users=${devices.size}, devices=${devices.values.sumOf { it.size }})"
            is IdentityViolations -> "IdentityViolations(users=${userIds.size})"
            is CrossVerificationRequired -> "CrossVerificationRequired"
            is Transient -> "Transient"
            is Failed -> "Failed"
        }
}
