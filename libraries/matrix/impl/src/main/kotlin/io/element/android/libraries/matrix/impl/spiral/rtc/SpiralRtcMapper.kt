/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.rtc

import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinConfiguration
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcLeaveReason
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import org.matrix.rustcomponents.sdk.MatrixRtcCallIntent
import org.matrix.rustcomponents.sdk.MatrixRtcEncryptionKey
import org.matrix.rustcomponents.sdk.MatrixRtcJoinConfiguration
import org.matrix.rustcomponents.sdk.MatrixRtcLeaveReason
import org.matrix.rustcomponents.sdk.MatrixRtcMembership
import org.matrix.rustcomponents.sdk.MatrixRtcNotificationType
import org.matrix.rustcomponents.sdk.MatrixRtcSessionUpdate
import org.matrix.rustcomponents.sdk.MatrixRtcTransportCredentials

internal fun SpiralRtcJoinConfiguration.map() = MatrixRtcJoinConfiguration(
    membershipExpiryMs = membershipExpiry.inWholeMilliseconds.toULong(),
    encryptMedia = encryptMedia,
    notificationType = when (notificationType) {
        RtcNotificationType.RING -> MatrixRtcNotificationType.RING
        RtcNotificationType.NOTIFY -> MatrixRtcNotificationType.NOTIFICATION
        null -> null
    },
    callIntent = callIntent?.map(),
    language = language,
)

internal fun CallIntent.map(): MatrixRtcCallIntent = when (this) {
    CallIntent.AUDIO -> MatrixRtcCallIntent.AUDIO
    CallIntent.VIDEO -> MatrixRtcCallIntent.VIDEO
}

internal fun MatrixRtcMembership.map() = SpiralRtcMembership(
    userId = UserId(userId),
    deviceId = DeviceId(deviceId),
    identity = identity,
    language = language,
)

internal fun MatrixRtcTransportCredentials.map() = SpiralRtcCredentials(
    url = url,
    token = token,
    identity = identity,
)

internal fun MatrixRtcSessionUpdate.map(): SpiralRtcUpdate = when (this) {
    is MatrixRtcSessionUpdate.MembershipsChanged -> SpiralRtcUpdate.MembershipsChanged(memberships.map { it.map() })
    is MatrixRtcSessionUpdate.OwnEncryptionKeyChanged -> SpiralRtcUpdate.OwnEncryptionKeyChanged(key.map())
    is MatrixRtcSessionUpdate.EncryptionKeyReceived -> SpiralRtcUpdate.EncryptionKeyReceived(key.map())
    is MatrixRtcSessionUpdate.Ended -> SpiralRtcUpdate.Ended(
        reason = when (reason) {
            MatrixRtcLeaveReason.USER_HUNG_UP -> SpiralRtcLeaveReason.USER_HUNG_UP
            MatrixRtcLeaveReason.ERROR -> SpiralRtcLeaveReason.ERROR
        }
    )
}

private fun MatrixRtcEncryptionKey.map() = SpiralRtcKey(
    participantIdentity = participantIdentity,
    index = index.toInt(),
    key = key,
)
