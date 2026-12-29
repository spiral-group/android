/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.theme.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.BubbleInk
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.ProvideBubbleInk
import io.element.android.compound.theme.spiralColors
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * A multiple choice poll's checked answer in the own bubble: the box is white on the blue (BubbleInk), and its tick is the blue, not
 * the white of a tick on Element's blue box, which would leave a plain white square.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CheckboxOnOwnInkTest : RobolectricTest() {
    @Test
    fun `a checked box on the own blue draws its tick in the blue`() = runAndroidComposeUiTest<ComponentActivity> {
        var fill = Color.Unspecified
        setContent {
            ElementTheme {
                fill = ElementTheme.spiralColors.ownBubble
                Box(Modifier.background(fill).testTag("bubble")) {
                    ProvideBubbleInk(BubbleInk.Solid) {
                        Checkbox(checked = true, onCheckedChange = null)
                    }
                }
            }
        }
        val pixels = onNodeWithTag("bubble").captureToImage().toPixelMap()
        // Inside the box, the white box and the blue tick: some pixels of the fill's colour are the tick's
        var white = 0
        var blue = 0
        val box = pixels.width / 4
        for (x in pixels.width / 2 - box / 2 until pixels.width / 2 + box / 2) {
            for (y in pixels.height / 2 - box / 2 until pixels.height / 2 + box / 2) {
                val p = pixels[x, y]
                if (p.isLike(Color.White)) white++
                if (p.isLike(fill)) blue++
            }
        }
        assertThat(white).isGreaterThan(0)
        assertThat(blue).isGreaterThan(0)
    }

    private fun Color.isLike(other: Color) =
        abs(red - other.red) < 0.06f && abs(green - other.green) < 0.06f && abs(blue - other.blue) < 0.06f
}
