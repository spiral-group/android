/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.timeline.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralSenderAvatarTest : RobolectricTest() {
    @Test
    fun `the badge of an agent that writes is whole`() {
        // The same letters, so the same colour of the name: all that differs is the badge
        val agent = draw("@agent-x:domain")
        val person = draw("@aegnt-x:domain")
        val badge = (0 until agent.width).flatMap { x -> (0 until agent.height).map { y -> x to y } }.filter { (x, y) -> agent[x, y] != person[x, y] }
        assertThat(badge).isNotEmpty()
        // Its disc of 13, and its ring on the picture
        assertThat(badge.maxOf { it.first } - badge.minOf { it.first } + 1).isAtLeast(14)
        assertThat(badge.maxOf { it.second } - badge.minOf { it.second } + 1).isAtLeast(14)
    }

    private fun draw(id: String): PixelMap {
        var pixels: PixelMap? = null
        val event = aTimelineItemEvent(groupPosition = TimelineItemGroupPosition.First).let {
            it.copy(senderId = UserId(id), senderAvatar = it.senderAvatar.copy(id = id, url = "url"))
        }
        runAndroidComposeUiTest<ComponentActivity> {
            setSafeContent {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ElementPreview(drawableFallbackForImages = CommonDrawables.sample_avatar) {
                        ATimelineItemEventRow(event = event)
                    }
                }
            }
            waitForIdle()
            pixels = onRoot().captureToImage().toPixelMap()
        }
        return pixels!!
    }
}
