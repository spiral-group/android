/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * @property userId the member.
 * @property deviceId the member's device in the call.
 * @property identity the participant's name on the media server.
 * @property language as the participant published it, not checked.
 */
data class SpiralRtcMembership(
    val userId: UserId,
    val deviceId: DeviceId,
    val identity: String,
    val language: String?,
)
