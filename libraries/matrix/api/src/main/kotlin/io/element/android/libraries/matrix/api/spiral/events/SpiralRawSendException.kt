/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.events

import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * Why a raw send was refused.
 */
sealed class SpiralRawSendException(message: String, cause: Throwable?) : Exception(message, cause) {
    /** A verified user, or this one, has devices they didn't sign. */
    class InsecureDevices(val devices: Map<UserId, List<DeviceId>>, cause: Throwable? = null) :
        SpiralRawSendException("A verified user has devices they did not sign", cause)

    /** A verified user has a new identity. */
    class IdentityViolations(val userIds: List<UserId>, cause: Throwable? = null) :
        SpiralRawSendException("A verified user has a new identity", cause)

    /** This device is not verified. */
    class CrossVerificationRequired(cause: Throwable? = null) : SpiralRawSendException("This device is not verified", cause)

    /**
     * A post's write (its transaction id the SDK's `spiral-write-`) may have reached the server: a try of it may have been taken (one cut
     * by its timeout or by the bound, 29 s from [SpiralWriteStart]; a connection that broke after it opened; a 5xx), whatever the later
     * tries met, or an earlier call said so (`mayHaveSent`). Not «not sent»: the post is answered as for a write sent, the write is kept,
     * and it is sent again later under the same transaction id with `mayHaveSent`, which the server keeps as one event, until a send
     * answers its event or its event returns (the SDK's `RawSendError::MaybeSent`, spiral.26).
     */
    class MaybeSent(cause: Throwable? = null) : SpiralRawSendException("The write may have been sent", cause)

    class Other(message: String, val details: String? = null, cause: Throwable? = null) : SpiralRawSendException(message, cause)

    /** For a log: the refusal's kind, and how many users and devices it names; never who, nor the SDK's text. */
    val logDescription: String
        get() = when (this) {
            is InsecureDevices -> "InsecureDevices(users=${devices.size}, devices=${devices.values.sumOf { it.size }})"
            is IdentityViolations -> "IdentityViolations(users=${userIds.size})"
            is CrossVerificationRequired -> "CrossVerificationRequired"
            is MaybeSent -> "MaybeSent"
            is Other -> "Other"
        }
}

/** A raw send's failure for a log: a refusal's [SpiralRawSendException.logDescription], any other failure's class. */
val Throwable.sendLogDescription: String
    get() = (this as? SpiralRawSendException)?.logDescription ?: javaClass.simpleName
