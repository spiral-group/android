/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

/**
 * How far the phone's keyboard will reach before it opens, for a row placed for a field or asked whether a field fits above it: the last
 * keyboard seen in a window of this height (a rotation or a split window changes both, and each orientation keeps its own), else two fifths
 * of the window, but never less than what a phone keyboard takes ([expected]'s `atLeast`: two fifths of a landscape window fall short).
 */
internal class SpiralPostKeyboardMemory {
    // By window height, the newest last; a few heights at most (portrait, landscape, a split or two)
    private val heights = LinkedHashMap<Int, Int>()

    /** A keyboard [height] pixels high over a window [windowHeight] high; a closed one (0) says nothing. */
    fun seen(height: Int, windowHeight: Int) {
        if (height <= 0) return
        heights.remove(windowHeight)
        heights[windowHeight] = height
        if (heights.size > MAX_HEIGHTS) heights.remove(heights.keys.first())
    }

    fun expected(windowHeight: Int, atLeast: Int = 0): Int = heights[windowHeight] ?: maxOf(windowHeight * 2 / 5, atLeast)

    companion object {
        /** Every row's: the keyboard is the phone's. Main thread only. */
        val shared = SpiralPostKeyboardMemory()

        private const val MAX_HEIGHTS = 4
    }
}
