/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

/**
 * Where a drag down has taken a page of the viewer, and whether letting go there closes it (W10 § 6.1; iOS
 * `MediaViewerDrag`, `MediaViewerController.swift`). Every length is in dp, the speed in dp per second.
 *
 * @param x how far the finger moved sideways since the drag started.
 * @param y how far it moved down; up is negative.
 * @param height the viewer's height.
 */
data class MediaViewerDrag(
    val x: Float,
    val y: Float,
    val height: Float,
) {
    /** How far the drag has gone towards closing, from 0 to 1, over half the screen. Up counts as nothing. */
    val progress: Float
        get() = if (height <= 0f) 0f else (y.coerceAtLeast(0f) / (height / 2f)).coerceIn(0f, 1f)

    /** The page shrinks to 85 % at half the screen. */
    val scale: Float get() = 1f - SHRINK * progress

    /** The page follows the finger down, and sideways only while it is below where it started. */
    val translationX: Float get() = if (y > 0f) x else 0f
    val translationY: Float get() = y.coerceAtLeast(0f)

    /** The black behind the page fades as it goes. */
    val backgroundAlpha: Float get() = 1f - progress

    /** Past [CLOSING_DISTANCE], or a flick faster than [CLOSING_SPEED] that ended below where it started. */
    fun closes(velocityY: Float): Boolean = y > CLOSING_DISTANCE || velocityY > CLOSING_SPEED && y > 0f

    companion object {
        const val CLOSING_DISTANCE = 120f
        const val CLOSING_SPEED = 900f
        private const val SHRINK = 0.15f
    }
}
