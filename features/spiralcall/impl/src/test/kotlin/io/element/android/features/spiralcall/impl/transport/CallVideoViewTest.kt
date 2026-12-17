/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.transport

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import livekit.org.webrtc.VideoSink
import org.junit.Test

/** A picture's renderer joins its track once, and leaves it with its view or when another video takes its place. */
class CallVideoViewTest : RobolectricTest() {
    private class Sinks {
        val added = mutableListOf<VideoSink>()
        val removed = mutableListOf<VideoSink>()
        fun video() = CallVideo(initRenderer = {}, initTextureRenderer = {}, addSink = { added += it }, removeSink = { removed += it })
    }

    @Test
    fun `the peer's picture joins its track once, however often it is drawn, and leaves with its view`() = checkOnce(isOverlay = false)

    @Test
    fun `our own picture joins its track once, however often it is drawn, and leaves with its view`() = checkOnce(isOverlay = true)

    private fun checkOnce(isOverlay: Boolean) = runAndroidComposeUiTest<ComponentActivity> {
        val first = Sinks()
        val second = Sinks()
        var video by mutableStateOf(first.video())
        var mirror by mutableStateOf(false)
        var isShown by mutableStateOf(true)
        setContent {
            if (isShown) CallVideoView(video, mirror = mirror, fill = true, isOverlay = isOverlay)
        }
        waitForIdle()
        repeat(3) {
            mirror = !mirror
            waitForIdle()
        }
        assertThat(first.added).hasSize(1)
        assertThat(first.removed).isEmpty()
        // Another video takes the view's place: the first leaves, the second joins once
        video = second.video()
        waitForIdle()
        assertThat(first.removed).containsExactlyElementsIn(first.added)
        assertThat(second.added).hasSize(1)
        isShown = false
        waitForIdle()
        assertThat(second.removed).containsExactlyElementsIn(second.added)
    }
}
