/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineRoomInfo
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.aFakeTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/**
 * What a bubble shows over itself, in pixels. A text's bubble isn't cut by its shape, so its ripple is a layer of its own, with the same
 * source as the click: here a pointer over it, whose highlight stands still.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralBubblePressTest : RobolectricTest() {
    @Test
    fun `a pointer lights a text's bubble up to its curve`() = runAndroidComposeUiTest<ComponentActivity> {
        setBubble(aTimelineItemTextContent())
        assertLightsUpWithinItsCurve()
    }

    @Test
    fun `a pointer lights a picture's bubble up to its curve`() = runAndroidComposeUiTest<ComponentActivity> {
        setBubble(aTimelineItemImageContent())
        assertLightsUpWithinItsCurve()
    }

    @Test
    fun `a picture is cut by its bubble's corners`() = runAndroidComposeUiTest<ComponentActivity> {
        setBubble(aTimelineItemImageContent())
        val pixels = bubble()
        assertThat(pixels[0, 0]).isNotEqualTo(CONTENT)
        assertThat(pixels[pixels.width / 2, pixels.height / 2]).isEqualTo(CONTENT)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertLightsUpWithinItsCurve() {
        val before = bubble()
        onNodeWithTag(TestTags.messageBubble.value, useUnmergedTree = true).performMouseInput { moveTo(center) }
        waitForIdle()
        val lit = bubble()
        val (x, y) = before.width / 2 to before.height / 2
        assertThat(lit[x, y]).isNotEqualTo(before[x, y])
        listOf(0 to 0, before.width - 1 to 0, 0 to before.height - 1, before.width - 1 to before.height - 1).forEach { (cornerX, cornerY) ->
            assertThat(lit[cornerX, cornerY]).isEqualTo(before[cornerX, cornerY])
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.bubble(): PixelMap =
        onNodeWithTag(TestTags.messageBubble.value, useUnmergedTree = true).captureToImage().toPixelMap()

    private fun AndroidComposeUiTest<ComponentActivity>.setBubble(content: TimelineItemEventContent) {
        val event = aTimelineItemEvent(content = content, isMine = true)
        setSafeContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories(),
            ) {
                SpiralBubble(
                    event = event,
                    baseStyle = event.bubbleStyle(Timeline.Mode.Live, isLargeText = false, isSharingLocationNow = false),
                    showsName = false,
                    timelineMode = Timeline.Mode.Live,
                    timelineRoomInfo = aTimelineRoomInfo(),
                    timelineProtectionState = aTimelineProtectionState(),
                    onContentClick = {},
                    onLongClick = {},
                    onUserDataClick = {},
                    inReplyToClick = {},
                    eventSink = {},
                ) { modifier, _ -> Box(modifier.size(200.dp, 120.dp).background(CONTENT)) }
            }
        }
        waitForIdle()
    }

    private companion object {
        val CONTENT = Color.Red
    }
}
