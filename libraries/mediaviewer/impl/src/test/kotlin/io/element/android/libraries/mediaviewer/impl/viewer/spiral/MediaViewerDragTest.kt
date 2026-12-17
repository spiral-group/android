/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** iOS's `MediaViewerDragTests`, plus the edges of both thresholds (A16 plan § 3.7 commit 1). */
class MediaViewerDragTest {
    private val height = 800f

    private data class Vector(val y: Float, val velocity: Float, val closes: Boolean)

    private val vectors = listOf(
        // A short slow drag springs back; a long one closes.
        Vector(y = 60f, velocity = 200f, closes = false),
        Vector(y = 140f, velocity = 0f, closes = true),
        // The distance: 120 dp is the edge.
        Vector(y = 119f, velocity = 0f, closes = false),
        Vector(y = 121f, velocity = 0f, closes = true),
        // The speed: 900 dp/s is the edge, however short the drag.
        Vector(y = 30f, velocity = 899f, closes = false),
        Vector(y = 30f, velocity = 901f, closes = true),
        Vector(y = 30f, velocity = 1200f, closes = true),
        // Up never closes, however fast; nor a flick that ended where it started.
        Vector(y = -10f, velocity = 1200f, closes = false),
        Vector(y = -300f, velocity = 0f, closes = false),
        Vector(y = 0f, velocity = 5000f, closes = false),
    )

    @Test
    fun `the drag closes past 120 dp or with a flick faster than 900 dp per second`() {
        vectors.forEach { v ->
            assertWithMessage(v.toString()).that(MediaViewerDrag(x = 0f, y = v.y, height = height).closes(v.velocity)).isEqualTo(v.closes)
        }
    }

    @Test
    fun `the page follows the finger and shrinks to 85 percent at half the screen`() {
        val halfway = MediaViewerDrag(x = 10f, y = 200f, height = height)
        assertThat(halfway.progress).isEqualTo(0.5f)
        assertThat(halfway.translationX).isEqualTo(10f)
        assertThat(halfway.translationY).isEqualTo(200f)
        assertThat(halfway.scale).isWithin(0.0001f).of(0.925f)
        assertThat(halfway.backgroundAlpha).isEqualTo(0.5f)

        val past = MediaViewerDrag(x = 0f, y = 700f, height = height)
        assertThat(past.progress).isEqualTo(1f)
        assertThat(past.scale).isWithin(0.0001f).of(0.85f)
        assertThat(past.backgroundAlpha).isEqualTo(0f)
    }

    @Test
    fun `dragged up the page neither moves nor grows`() {
        val up = MediaViewerDrag(x = 40f, y = -50f, height = height)
        assertThat(up.progress).isEqualTo(0f)
        assertThat(up.translationY).isEqualTo(0f)
        assertThat(up.translationX).isEqualTo(0f)
        assertThat(up.scale).isEqualTo(1f)
        assertThat(up.backgroundAlpha).isEqualTo(1f)
    }

    @Test
    fun `a viewer without a height has gone nowhere`() {
        assertThat(MediaViewerDrag(x = 0f, y = 100f, height = 0f).progress).isEqualTo(0f)
    }
}
