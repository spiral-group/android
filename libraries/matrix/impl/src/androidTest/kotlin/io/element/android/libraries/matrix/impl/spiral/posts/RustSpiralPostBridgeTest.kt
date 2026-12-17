/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeCode
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeRequest
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The app's mapping of the SDK's post bridge, with what only a device shows: a frame that bypasses the shell can put a raw lone surrogate
 * in its method or its arguments, which the bindings would refuse; it reaches the SDK as U+FFFD, as iOS's does, and is answered.
 */
@RunWith(AndroidJUnit4::class)
class RustSpiralPostBridgeTest {
    private val sut = RustSpiralPostBridge()

    @Test
    fun aLoneSurrogateInTheMethodIsAnsweredAsAMethodNotGranted() {
        val request = sut.request("state.shared.read\ud800", "null", SpiralAppCapability.entries)
        assertThat(request).isEqualTo(SpiralBridgeRequest.Refused(sut.failure(SpiralBridgeCode.Rejected, "not granted: state.shared.read�")))
    }

    @Test
    fun aLoneSurrogateInTheArgumentsIsReadAsUFFFD() {
        val write = sut.request("state.shared.write", "{\"op\":{\"set\":{\"path\":[\"x\"],\"value\":\"\udc00\"}}}", SpiralAppCapability.entries)
        assertThat(write).isEqualTo(SpiralBridgeRequest.SharedWrite(opJson = "{\"set\":{\"path\":[\"x\"],\"value\":\"�\"}}", summaryJson = null))
        val state = sut.request("state.private.write", "{\"state\":{\"seal\":\"a\ud800b\"}}", SpiralAppCapability.entries)
        assertThat(state).isEqualTo(SpiralBridgeRequest.PrivateWrite(stateJson = "{\"seal\":\"a�b\"}"))
    }

    @Test
    fun aLoneSurrogateInAReplyOrAMessageIsSentAsUFFFD() {
        assertThat(sut.ok("{\"state\":\"\ud800\"}")).isEqualTo("{\"ok\":true,\"data\":{\"state\":\"�\"}}")
        assertThat(sut.failure(SpiralBridgeCode.Rejected, "x\udfff")).isEqualTo("{\"ok\":false,\"code\":\"rejected\",\"message\":\"x�\"}")
    }
}
