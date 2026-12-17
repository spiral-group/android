/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * @property encryptMedia whether the media is end-to-end encrypted.
 * @property notificationType what a new call sends to the room; `null` joins silently.
 * @property callIntent audio or video, published in the membership.
 * @property language published as it is in the membership, which is not encrypted.
 * @property membershipExpiry how long the membership lasts unless it is renewed.
 */
data class SpiralRtcJoinConfiguration(
    val encryptMedia: Boolean,
    val notificationType: RtcNotificationType?,
    val callIntent: CallIntent?,
    val language: String? = null,
    val membershipExpiry: Duration = 4.hours,
)
