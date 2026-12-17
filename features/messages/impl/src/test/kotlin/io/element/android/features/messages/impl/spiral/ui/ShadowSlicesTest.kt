/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class ShadowSlicesTest {
    /** A view and its corners, clockwise from the top left, at a density: the blur is 12 dp, drawn over twice that, and 3 dp down. */
    private data class Case(val name: String, val width: Int, val height: Int, val radii: List<Int>, val density: Float) {
        val pad = (24 * density).toInt()
        val offsetY = Math.round(3 * density)
        val cap = radii.max()
    }

    private fun radii(density: Float, vararg dp: Int) = dp.map { Math.round(it * density) }

    private val cases = listOf(1f, 2.75f, 3.5f).flatMap { density ->
        listOf(
            Case("own bubble", (260 * density).toInt(), (64 * density).toInt(), radii(density, 18, 18, 6, 18), density),
            Case("their bubble", (200 * density).toInt(), (37 * density).toInt(), radii(density, 18, 18, 18, 6), density),
            Case("long bubble", (290 * density).toInt(), (400 * density).toInt(), radii(density, 18, 18, 18, 6), density),
            Case("capsule", (90 * density).toInt(), 2 * (13 * density).toInt(), List(4) { (13 * density).toInt() }, density),
        )
    }

    @Test
    fun `under a solid surface the shadow shows as the whole one wherever the surface lets it`() {
        cases.forEach { case ->
            val whole = case.drawn(isCovered = false)
            val ring = case.drawn(isCovered = true)
            (whole.keys + ring.keys).filterNot { (x, y) -> case.hides(x, y) }.forEach { pixel ->
                assertWithMessage("$case at $pixel").that(ring[pixel]).isEqualTo(whole[pixel])
            }
        }
    }

    @Test
    fun `under a solid surface only the corners and the edges are drawn`() {
        cases.forEach { case ->
            val ring = case.drawn(isCovered = true)
            val middle = case.width / 2 to case.height / 2
            assertWithMessage("$case").that(ring).doesNotContainKey(middle)
            assertWithMessage("$case").that(case.drawn(isCovered = false)).containsKey(middle)
        }
    }

    @Test
    fun `a view smaller than its corners takes the whole texture`() {
        val slices = shadowSlices(width = 20, height = 60, pad = 24, cap = 18, offsetY = 3, isCovered = true)
        assertThat(slices).containsExactly(ShadowSlice(0, 0, 85, 85, -24, -21, 68, 108))
    }

    @Test
    fun `a capsule of an odd height takes the whole texture`() {
        assertThat(shadowSlices(width = 120, height = 37, pad = 24, cap = 19, offsetY = 3, isCovered = true)).hasSize(1)
        assertThat(shadowSlices(width = 120, height = 38, pad = 24, cap = 19, offsetY = 3, isCovered = true).size).isGreaterThan(1)
    }

    @Test
    fun `the strips along a solid surface reach a pixel under its blended edge`() {
        cases.forEach { case ->
            val ring = case.drawn(isCovered = true)
            val (x, y) = case.width / 2 to case.height / 2
            listOf(x to 0, x to case.height - 1, 0 to y, case.offsetY to y, case.width - 1 to y, case.width - 1 - case.offsetY to y)
                .filterNot { (_, py) -> case.name == "capsule" && py == y }
                .forEach { assertWithMessage("$case at $it").that(ring).containsKey(it) }
        }
    }

    @Test
    fun `a view of no size has no shadow`() {
        assertThat(shadowSlices(width = 0, height = 60, pad = 24, cap = 18, offsetY = 3, isCovered = false)).isEmpty()
    }

    /** The texture's pixel on each pixel of the screen; drawing one twice would blend it twice. */
    private fun Case.drawn(isCovered: Boolean): Map<Pair<Int, Int>, Pair<Int, Int>> {
        val pixels = HashMap<Pair<Int, Int>, Pair<Int, Int>>()
        shadowSlices(width, height, pad, cap, offsetY, isCovered).forEach { slice ->
            assertThat(slice.srcWidth == slice.dstWidth || slice.srcWidth == 1).isTrue()
            assertThat(slice.srcHeight == slice.dstHeight || slice.srcHeight == 1).isTrue()
            for (y in 0 until slice.dstHeight) {
                for (x in 0 until slice.dstWidth) {
                    val source = slice.srcX + minOf(x, slice.srcWidth - 1) to slice.srcY + minOf(y, slice.srcHeight - 1)
                    val before = pixels.put(slice.dstX + x to slice.dstY + y, source)
                    assertWithMessage("$this draws ${slice.dstX + x}, ${slice.dstY + y} once").that(before).isNull()
                }
            }
        }
        return pixels
    }

    /** Whether the surface covers the whole of a pixel, so that nothing of the shadow under it shows. */
    private fun Case.hides(x: Int, y: Int): Boolean = listOf(x to y, x + 1 to y, x to y + 1, x + 1 to y + 1).all { (px, py) ->
        val (topLeft, topRight, bottomRight, bottomLeft) = radii
        px in 0..width && py in 0..height &&
            isWithin(topLeft - px, topLeft - py, topLeft) &&
            isWithin(px - (width - topRight), topRight - py, topRight) &&
            isWithin(px - (width - bottomRight), py - (height - bottomRight), bottomRight) &&
            isWithin(bottomLeft - px, py - (height - bottomLeft), bottomLeft)
    }

    /** [dx] and [dy] past a corner's centre towards the corner: inside its curve, or not in the corner at all. */
    private fun isWithin(dx: Int, dy: Int, radius: Int) = dx <= 0 || dy <= 0 || dx * dx + dy * dy <= radius * radius
}
