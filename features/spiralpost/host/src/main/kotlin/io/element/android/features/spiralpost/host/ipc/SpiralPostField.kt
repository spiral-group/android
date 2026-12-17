/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.ipc

/**
 * Where a post's field that took a tap sits in its slot's window, in pixels, as `:posts` says (`ISpiralPostsClient.field`). The page laid
 * it out, so it is hostile: the main process uses it only through [within], and only to place the row the post shows in.
 */
data class SpiralPostField(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    /** The part of it inside a window of [width] × [height] pixels; none when nothing of it is, or the window has no size. */
    fun within(width: Int, height: Int): SpiralPostField? {
        if (width <= 0 || height <= 0) return null
        val inside = SpiralPostField(
            left = left.coerceIn(0, width),
            top = top.coerceIn(0, height),
            right = right.coerceIn(0, width),
            bottom = bottom.coerceIn(0, height),
        )
        return inside.takeIf { it.left < it.right && it.top < it.bottom }
    }
}
