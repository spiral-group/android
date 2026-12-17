/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** An animated scroll lays out every row it passes, so a far one cuts to a little short of its target first (W3 § 3.8). */
object TimelineJump {
    private const val LONGEST_SCROLL = 24
    private const val FINAL_RUN = 8

    /** The row to place before animating to [target]; null when that isn't far from the rows on screen. */
    fun cutTo(current: IntRange, target: Int): Int? = when {
        target > current.last + LONGEST_SCROLL -> target - FINAL_RUN
        target < current.first - LONGEST_SCROLL -> target + FINAL_RUN
        else -> null
    }
}
