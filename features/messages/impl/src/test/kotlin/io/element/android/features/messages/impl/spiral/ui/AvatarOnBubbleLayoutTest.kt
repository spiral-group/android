/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** With a density of 1, a dp is a pixel: the row is 400 wide, the avatar 32 + 8, the column at most 340, 4 between its children. */
class AvatarOnBubbleLayoutTest : RobolectricTest() {
    @Test
    fun `a row the lazy list only premeasures places none of its children`() = runAndroidComposeUiTest<ComponentActivity> {
        // Prefetch measures a row ahead of the scroll and places it only once it scrolls in. A child placed while the row is only
        // measured is what made Compose UI 1.12's RectManager throw "LayoutNode … not found in RectList" on a fling.
        assertThat(childrenPlaced(placeTheRow = false)).isEmpty()
    }

    @Test
    fun `a row that is placed places all its children, which the probe sees`() = runAndroidComposeUiTest<ComponentActivity> {
        // The control of the test above: its probe fires when a child is placed, so its empty answer means something
        assertThat(childrenPlaced(placeTheRow = true)).containsExactly("avatar", "head", "tail")
    }

    /** Which of the row's children ran their placement, when its parent measures it and places it or not. */
    private fun AndroidComposeUiTest<ComponentActivity>.childrenPlaced(placeTheRow: Boolean): Set<String> {
        val placed = mutableSetOf<String>()
        setContent {
            Layout(
                content = {
                    AvatarOnBubbleLayout(
                        isMine = false,
                        avatar = { Box(Modifier.size(32.dp).placed { placed += "avatar" }) },
                        head = { Box(Modifier.size(100.dp, 40.dp).placed { placed += "head" }) },
                        tail = { Box(Modifier.size(60.dp, 20.dp).placed { placed += "tail" }) },
                    )
                },
            ) { measurables, constraints ->
                val placeables = measurables.map { it.measure(constraints) }
                layout(constraints.maxWidth, 0) {
                    if (placeTheRow) placeables.forEach { it.place(0, 0) }
                }
            }
        }
        waitForIdle()
        return placed
    }

    @Test
    fun `the avatar stands on the bubble's bottom, what hangs under the bubble goes below it`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(isMine = false, withAvatar = true, nameHeight = 16, tailHeights = listOf(20, 30))
        assertThat(bounds("avatar")).isEqualTo(rect(0, 32, 32, 64))
        assertThat(bounds("name")).isEqualTo(rect(40, 0, 140, 16))
        assertThat(bounds("bubble")).isEqualTo(rect(40, 20, 240, 64))
        assertThat(bounds("tail0")).isEqualTo(rect(40, 68, 100, 88))
        assertThat(bounds("tail1")).isEqualTo(rect(40, 92, 100, 122))
        assertThat(bounds("row")).isEqualTo(rect(0, 0, 400, 122))
    }

    @Test
    fun `an avatar taller than the bubble pushes the column down, bottoms still on one line`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(isMine = false, withAvatar = true, bubbleHeight = 20, tailHeights = listOf(10))
        assertThat(bounds("avatar")).isEqualTo(rect(0, 0, 32, 32))
        assertThat(bounds("bubble")).isEqualTo(rect(40, 12, 240, 32))
        assertThat(bounds("tail0")).isEqualTo(rect(40, 36, 100, 46))
        assertThat(bounds("row")).isEqualTo(rect(0, 0, 400, 46))
    }

    @Test
    fun `an outgoing row packs at the end and aligns each child to the column's end`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(isMine = true, withAvatar = false, tailHeights = listOf(20))
        assertThat(bounds("bubble")).isEqualTo(rect(200, 0, 400, 44))
        assertThat(bounds("tail0")).isEqualTo(rect(340, 48, 400, 68))
    }

    @Test
    fun `right to left, the avatar is at the right and the column to its left`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(isMine = false, withAvatar = true, tailHeights = listOf(20), layoutDirection = LayoutDirection.Rtl)
        assertThat(bounds("avatar")).isEqualTo(rect(368, 12, 400, 44))
        assertThat(bounds("bubble")).isEqualTo(rect(160, 0, 360, 44))
        assertThat(bounds("tail0")).isEqualTo(rect(300, 48, 360, 68))
    }

    @Test
    fun `the column is no wider than the room the avatar leaves`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(isMine = false, withAvatar = true, bubbleWidth = 1000, rowWidth = 300)
        assertThat(bounds("bubble")).isEqualTo(rect(40, 0, 300, 44))
    }

    @Test
    fun `the column is no wider than its limit`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(isMine = false, withAvatar = true, bubbleWidth = 1000, rowWidth = 600)
        assertThat(bounds("bubble")).isEqualTo(rect(40, 0, 380, 44))
    }

    @Test
    fun `a row with the avatar column but no avatar keeps the gap`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(isMine = false, withAvatar = true, avatarSize = 0)
        assertThat(bounds("bubble")).isEqualTo(rect(40, 0, 240, 44))
        assertThat(bounds("row")).isEqualTo(rect(0, 0, 400, 44))
    }

    private fun AndroidComposeUiTest<ComponentActivity>.bounds(tag: String) = onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun AndroidComposeUiTest<ComponentActivity>.setRow(
        isMine: Boolean,
        withAvatar: Boolean,
        avatarSize: Int = 32,
        nameHeight: Int? = null,
        bubbleWidth: Int = 200,
        bubbleHeight: Int = 44,
        tailHeights: List<Int> = emptyList(),
        rowWidth: Int = 400,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f), LocalLayoutDirection provides layoutDirection) {
            // Exactly the row's width, whatever the test window's (320 wide)
            Layout(content = {
                AvatarOnBubbleLayout(
                    isMine = isMine,
                    avatar = if (withAvatar) {
                        { Box { Box(Modifier.size(avatarSize.dp).testTag("avatar")) } }
                    } else {
                        null
                    },
                    head = {
                        nameHeight?.let { Box(Modifier.size(100.dp, it.dp).testTag("name")) }
                        Box(Modifier.size(bubbleWidth.dp, bubbleHeight.dp).testTag("bubble"))
                    },
                    tail = { tailHeights.forEachIndexed { i, h -> Tail(i, h) } },
                    modifier = Modifier.testTag("row"),
                )
            }) { measurables, constraints ->
                val placeable = measurables.single().measure(Constraints.fixedWidth(rowWidth))
                // Reported within the window's limits, so that the window doesn't centre a row wider than itself
                layout(constraints.constrainWidth(placeable.width), constraints.constrainHeight(placeable.height)) { placeable.place(0, 0) }
            }
        }
    }

    @Composable
    private fun Tail(index: Int, height: Int) = Box(Modifier.size(60.dp, height.dp).testTag("tail$index"))

    private fun rect(left: Int, top: Int, right: Int, bottom: Int) = DpRect(left.dp, top.dp, right.dp, bottom.dp)
}

/** Calls [onPlaced] when the node is placed: its placement block runs. */
private fun Modifier.placed(onPlaced: () -> Unit): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        onPlaced()
        placeable.place(0, 0)
    }
}
