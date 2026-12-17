/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.VideoSource
import org.junit.Test

/** PiP's rules (K1–K3 § 6.7, W7 § 9): when the screen may go there, and the window's shape. */
class PipSpecTest {
    private val remote = VideoSource(identity = "@mira:spiral.md:PIXEL", trackId = "TR_remote", isLocal = false)
    private val own = VideoSource(identity = "@me:spiral.md:PHONE", trackId = "TR_local", isLocal = true)

    @Test
    fun `a call with a picture may go to PiP, the peer's or our own`() {
        assertThat(aCallScreenState(CallStatus.Present(2, 0), remoteVideo = remote).canPip()).isTrue()
        assertThat(aCallScreenState(CallStatus.Present(2, 0), isCameraOn = true, localVideo = own).canPip()).isTrue()
    }

    @Test
    fun `a voice call, or one that is over, doesn't go to PiP`() {
        assertThat(aCallScreenState(CallStatus.Present(2, 0)).canPip()).isFalse()
        assertThat(aCallScreenState(CallStatus.Ended(CallEnd.RemoteEnded, null), remoteVideo = remote).canPip()).isFalse()
    }

    @Test
    fun `the window takes the stage's shape, 9-16 before it is measured`() {
        assertThat(pipAspect(0, 0)).isEqualTo(9 to 16)
        assertThat(pipAspect(1080, 1920)).isEqualTo(1080 to 1920)
        assertThat(pipAspect(1920, 1080)).isEqualTo(1920 to 1080)
    }

    @Test
    fun `a stage too long or too tall is kept a hair inside Android's 2·39 to 1`() {
        val (wideW, wideH) = pipAspect(3000, 1000)
        assertThat(wideW.toDouble() / wideH).isLessThan(2.39)
        assertThat(wideW.toDouble() / wideH).isAtLeast(2.37)
        val (tallW, tallH) = pipAspect(400, 1000)
        assertThat(tallW.toDouble() / tallH).isGreaterThan(1 / 2.39)
        assertThat(tallW.toDouble() / tallH).isAtMost(1 / 2.37)
    }

    @Test
    fun `the spec's shape follows its stage`() {
        assertThat(PipSpec(isAllowed = true, callId = "a", isMuted = false, stage = null).aspect).isEqualTo(9 to 16)
    }
}
