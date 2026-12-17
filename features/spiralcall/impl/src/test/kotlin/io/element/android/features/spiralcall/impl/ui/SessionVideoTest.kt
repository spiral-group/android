/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.transport.CallVideo
import io.element.android.tests.testutils.robolectric.RobolectricTest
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
}
