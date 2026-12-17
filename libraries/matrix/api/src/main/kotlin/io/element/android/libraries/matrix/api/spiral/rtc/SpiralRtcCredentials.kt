/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

/**
 * How to reach the media server.
 *
 * @property url the media server's address.
 * @property token a secret: never log or store it.
 * @property identity this participant's name on the media server.
 */
data class SpiralRtcCredentials(
    val url: String,
    val token: String,
    val identity: String,
) {
    override fun toString(): String = "SpiralRtcCredentials(url=$url, token=<redacted>, identity=$identity)"
}
