/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

/**
 * A participant's media key. Equal by content, and its `toString` doesn't show [key].
 *
 * @property participantIdentity whose key it is, by their name on the media server.
 * @property index the key's place in the participant's ring, 0 to 255.
 * @property key the key itself: never log it.
 */
class SpiralRtcKey(
    val participantIdentity: String,
    val index: Int,
    val key: ByteArray,
) {
    override fun equals(other: Any?): Boolean = this === other ||
        other is SpiralRtcKey &&
        participantIdentity == other.participantIdentity &&
        index == other.index &&
        key.contentEquals(other.key)

    override fun hashCode(): Int = 31 * (31 * participantIdentity.hashCode() + index) + key.contentHashCode()

    override fun toString(): String = "SpiralRtcKey(participantIdentity=$participantIdentity, index=$index, key=<redacted>)"
}
