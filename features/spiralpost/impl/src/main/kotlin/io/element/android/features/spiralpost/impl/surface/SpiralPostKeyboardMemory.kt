/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

/**
 * How far the phone's keyboard will reach before it opens, for a row placed for a field: the last keyboard seen, but only in a window of
 * the height it was seen in (a rotation or a split window changes both), else two fifths of the window.
 */
internal class SpiralPostKeyboardMemory {
    private var height = 0
    private var windowHeight = 0

    /** A keyboard [height] pixels high over a window [windowHeight] high; a closed one (0) says nothing. */
    fun seen(height: Int, windowHeight: Int) {
        if (height <= 0) return
        this.height = height
        this.windowHeight = windowHeight
    }

    fun expected(windowHeight: Int): Int = if (height > 0 && windowHeight == this.windowHeight) height else windowHeight * 2 / 5

    companion object {
        /** Every row's: the keyboard is the phone's. Main thread only. */
        val shared = SpiralPostKeyboardMemory()
    }
}
