/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.spiral

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** What the cold start's curtain draws, and the start screen's tile it moves into (cold-start-research.md § 4). */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LaunchLayerTest : RobolectricTest() {
    @Test
    fun `the start screen's tile is not drawn while the curtain is up, and is once it has gone`() = runAndroidComposeUiTest<ComponentActivity> {
        val curtain = SpiralLaunchCurtain()
        setContent {
            Box(Modifier.size(40.dp).background(Color.White)) {
                Box(
                    Modifier
                        .size(32.dp)
                        .spiralLaunchTarget(curtain)
                        .background(Color.Red)
                        .testTag(TARGET)
                )
            }
        }
        waitForIdle()
        assertThat(drawnRed()).isFalse()
        curtain.isOnScreen = false
        waitForIdle()
        assertThat(drawnRed()).isTrue()
    }

    @Test
    fun `the moving tile is where the move puts it, and on the start screen's tile at the end`() = runAndroidComposeUiTest<ComponentActivity> {
        val target = Rect(Offset(12f, 30f), Size(32f, 32f))
        var progress by mutableFloatStateOf(0f)
        setContent {
            ElementPreview {
                LaunchLogoLayer(handOff = LaunchHandOff.MoveIntoTarget, progress = { progress }, target = { target })
            }
        }
        waitForIdle()
        val atRest = tileIn(drawnImage())
        assertThat(atRest.width).isWithin(1f).of(spiralLogoTileSize.value * density.density)
        progress = 1f
        waitForIdle()
        val landed = tileIn(drawnImage())
        assertThat(landed.left).isWithin(1f).of(target.left)
        assertThat(landed.top).isWithin(1f).of(target.top)
        assertThat(landed.width).isWithin(1f).of(target.width)
        assertThat(landed.height).isWithin(1f).of(target.height)
    }

    /** The curtain's image as drawn, its layer's move included. */
    private fun AndroidComposeUiTest<ComponentActivity>.drawnImage(): Rect =
        onNodeWithTag(SPIRAL_LOGO_TILE_TAG).fetchSemanticsNode().boundsInRoot

    private fun AndroidComposeUiTest<ComponentActivity>.drawnRed(): Boolean {
        val pixels = onNodeWithTag(TARGET).captureToImage().toPixelMap()
        val middle = pixels[pixels.width / 2, pixels.height / 2]
        return middle.red > 0.9f && middle.green < 0.1f
    }

    private companion object {
        const val TARGET = "target"
    }
}
