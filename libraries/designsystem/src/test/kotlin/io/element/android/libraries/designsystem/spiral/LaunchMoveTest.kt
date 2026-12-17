/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The cold start's logo lands on the start screen's tile exactly, wherever that tile is (cold-start-research.md § 4). */
class LaunchMoveTest {
    // The curtain's tile, 96 dp at 2.625, in the middle of a 1080 x 2400 window; the start screen's 32 dp tile below the bar
    private val tile = Rect(Offset(414f, 1074f), Size(252f, 252f))
    private val start = Rect(Offset(42f, 146f), Size(84f, 84f))

    @Test
    fun `at the end the moved tile is the start screen's tile`() {
        assertThat(landed(tile, start, 1f)).isEqualTo(start)
    }

    @Test
    fun `it lands where the tile is in a right-to-left layout too`() {
        val rtl = Rect(Offset(1080f - 42f - 84f, 146f), Size(84f, 84f))
        assertThat(landed(tile, rtl, 1f)).isEqualTo(rtl)
    }

    @Test
    fun `at the start it hasn't moved, and on the way it is between`() {
        assertThat(landed(tile, start, 0f)).isEqualTo(tile)
        val half = landed(tile, start, 0.5f)
        assertThat(half.center).isEqualTo(Offset((tile.center.x + start.center.x) / 2, (tile.center.y + start.center.y) / 2))
        assertThat(half.width).isEqualTo((tile.width + start.width) / 2)
    }

    @Test
    fun `the tile is the middle of the image, so the image's move lands the tile`() {
        // The image of 152 dp the curtain draws, centred as the tile above
        val image = Rect(Offset(540f - 199.5f, 1200f - 199.5f), Size(399f, 399f))
        val inImage = tileIn(image)
        assertThat(inImage.center).isEqualTo(image.center)
        assertThat(inImage.width).isWithin(0.01f).of(252f)
        assertThat(landed(inImage, start, 1f)).isEqualTo(start)
    }

    /** What a layer with the move draws the tile as: scaled about its centre, then moved. */
    private fun landed(tile: Rect, target: Rect, progress: Float): Rect {
        val move = launchMove(tile = tile, target = target, progress = progress)
        val size = Size(tile.width * move.scaleX, tile.height * move.scaleY)
        val center = tile.center + move.translation
        return Rect(Offset(center.x - size.width / 2, center.y - size.height / 2), size)
    }
}
