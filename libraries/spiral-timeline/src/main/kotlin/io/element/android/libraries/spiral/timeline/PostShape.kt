/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import kotlin.math.roundToInt

/** The place an interactive post takes before any of it loads, which is also its size when it runs (W3 § 12.1). */
object PostShape {
    const val MAX_TALL_HEIGHT_DP = 300

    data class Size(val width: Int, val height: Int)

    /**
     * As wide as a bubble at [ratio], width over height (the SDK's `spiralPostDisplayAspect` of the post's aspect); one that is taller than
     * wide is at most [maxTallHeight] high. The result is in the unit of the two.
     */
    fun size(ratio: Double, maxWidth: Int, maxTallHeight: Int): Size {
        val height = maxWidth / ratio
        return if (ratio < 1 && height > maxTallHeight) {
            Size((maxTallHeight * ratio).roundToInt(), maxTallHeight)
        } else {
            Size(maxWidth, height.roundToInt())
        }
    }
}
