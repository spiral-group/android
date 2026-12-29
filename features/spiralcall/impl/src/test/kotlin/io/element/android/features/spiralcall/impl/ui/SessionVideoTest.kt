/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.transport.CallVideo
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.livekit.android.renderer.SurfaceViewRenderer
import livekit.org.webrtc.NV21Buffer
import livekit.org.webrtc.VideoFrame
import livekit.org.webrtc.VideoSink
import org.junit.Test

/** Check of a fix: the camera off, then on again, fetches our own picture's video anew and draws it. */
class SessionVideoTest : RobolectricTest() {
    @Test
    fun `a picture back on screen fetches its video again and draws it`() = runAndroidComposeUiTest<ComponentActivity> {
        val own = VideoSource(identity = "@me:spiral.md:PHONE", trackId = "TR_local", isLocal = true)
        val fetched = mutableListOf<VideoSource>()
        val drawn = mutableListOf<VideoSink>()
        var isCameraOn by mutableStateOf(true)
        setContent {
            if (isCameraOn) {
                SessionVideo(id = "call-1", source = own, look = VideoLook(mirror = true, inFrame = true)) { _, source ->
                    fetched += source
                    CallVideo(initRenderer = {}, initTextureRenderer = {}, addSink = { drawn += it }, removeSink = { drawn -= it })
                }
            }
        }
        waitForIdle()
        assertThat(fetched).containsExactly(own)
        assertThat(drawn).hasSize(1)
        isCameraOn = false
        waitForIdle()
        assertThat(drawn).isEmpty()
        isCameraOn = true
        waitForIdle()
        assertThat(fetched).containsExactly(own, own)
        assertThat(drawn).hasSize(1)
    }

    @Test
    fun `until a picture's first frame something else stands in its place`() = runAndroidComposeUiTest<ComponentActivity> {
        val sinks = mutableListOf<VideoSink>()
        val video = CallVideo(initRenderer = {}, initTextureRenderer = {}, addSink = { sinks += it }, removeSink = { sinks -= it })
        val peer = VideoSource(identity = "@peer:spiral.md:PHONE", trackId = "TR_peer", isLocal = false)
        setContent {
            SessionVideo(id = "call-1", source = peer, look = VideoLook(mirror = false, inFrame = false, meanwhile = { Text("card") })) { _, _ -> video }
        }
        waitForIdle()
        onNodeWithText("card").assertExists()
        // The renderer draws nothing here: whoever listens for the first frame is the other one
        val listener = sinks.single { it !is SurfaceViewRenderer }
        listener.onFrame(VideoFrame(NV21Buffer(ByteArray(6), 2, 2) {}, 0, 0L))
        waitForIdle()
        onNodeWithText("card").assertDoesNotExist()
        assertThat(sinks).doesNotContain(listener)
    }
}
