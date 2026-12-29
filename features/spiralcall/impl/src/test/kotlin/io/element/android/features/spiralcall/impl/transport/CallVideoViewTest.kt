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
import io.livekit.android.renderer.SurfaceViewRenderer
import livekit.org.webrtc.NV21Buffer
import livekit.org.webrtc.VideoFrame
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

    @Test
    fun `whoever listens for the first frame leaves with the video or the view, and hears of one frame only`() = runAndroidComposeUiTest<ComponentActivity> {
        val first = Sinks()
        val second = Sinks()
        val third = Sinks()
        var video by mutableStateOf(first.video())
        var isShown by mutableStateOf(true)
        var heard = 0
        setContent {
            if (isShown) CallVideoView(video, mirror = false, fill = true, onFirstFrame = { heard++ })
        }
        waitForIdle()
        assertThat(first.added).hasSize(2)
        video = second.video()
        waitForIdle()
        assertThat(first.removed).containsExactlyElementsIn(first.added)
        val listener = second.added.single { it !is SurfaceViewRenderer }
        listener.onFrame(VideoFrame(NV21Buffer(ByteArray(6), 2, 2) {}, 0, 0L))
        waitForIdle()
        assertThat(heard).isEqualTo(1)
        assertThat(second.removed).containsExactly(listener)
        video = third.video()
        waitForIdle()
        isShown = false
        waitForIdle()
        assertThat(third.removed).containsExactlyElementsIn(third.added)
        assertThat(heard).isEqualTo(1)
    }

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
