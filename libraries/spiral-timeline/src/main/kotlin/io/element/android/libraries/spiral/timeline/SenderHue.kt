/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** A person's colour in a group. It comes from their id alone, so it is the same in every room and on every device (W3 § 5). */
enum class SenderHue {
    Coral,
    Amber,
    Green,
    Teal,
    Azure,
    Violet,
    Magenta;

    companion object {
        fun of(userId: String): SenderHue {
            val hash = userId.encodeToByteArray().fold(5381u) { hash, byte -> hash * 33u + byte.toUByte() }
            return entries[(hash % entries.size.toUInt()).toInt()]
        }
    }
}
