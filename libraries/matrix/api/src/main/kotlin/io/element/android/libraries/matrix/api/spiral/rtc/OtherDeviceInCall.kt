/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom

/**
 * Whether a device of [userId] other than [deviceId] is among these memberships. «Mine» in a ring's rules means this device,
 * not the account (ANDROID-PLAN K3): this device's own membership, still there after its call, answers nothing.
 */
fun List<SpiralRtcMembership>.hasOtherDeviceOf(userId: UserId, deviceId: DeviceId): Boolean =
    any { it.userId == userId && it.deviceId != deviceId }

/**
 * Whether another device of this account than [ownDeviceId] is in the room's call, by the call memberships with their device
 * ids; null when they can't be read, which decides nothing. It only reads: the session made for it is never joined, and its
 * read asks the server only about members the store doesn't know, bounded.
 */
suspend fun BaseRoom.isOtherDeviceOfMineInCall(ownDeviceId: DeviceId): Boolean? {
    val rtc = spiral.createRtcSession().getOrNull() ?: return null
    return rtc.use { session -> session.memberships().getOrNull()?.hasOtherDeviceOf(sessionId, ownDeviceId) }
}
