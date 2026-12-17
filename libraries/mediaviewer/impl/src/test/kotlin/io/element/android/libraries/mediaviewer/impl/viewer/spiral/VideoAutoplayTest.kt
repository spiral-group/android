/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.mediaviewer.impl.viewer.spiral.VideoAutoplay.Action
import org.junit.Test

class VideoAutoplayTest {
    @Test
    fun `a page that settles plays once it is ready`() {
        val autoplay = VideoAutoplay(autoplay = true)
        autoplay.onDisplayedChange(true)
        assertThat(autoplay.decide(isDisplayed = true, isReady = false, isPlaying = false)).isEqualTo(Action.None)
        assertThat(autoplay.decide(isDisplayed = true, isReady = true, isPlaying = false)).isEqualTo(Action.Play)
    }

    @Test
    fun `a neighbour that is ready but not settled doesn't play`() {
        val autoplay = VideoAutoplay(autoplay = true)
        autoplay.onDisplayedChange(false)
        assertThat(autoplay.decide(isDisplayed = false, isReady = true, isPlaying = false)).isEqualTo(Action.None)
    }

    @Test
    fun `a paused video stays paused when the player gets ready again`() {
        val autoplay = VideoAutoplay(autoplay = true)
        autoplay.onDisplayedChange(true)
        assertThat(autoplay.decide(isDisplayed = true, isReady = true, isPlaying = false)).isEqualTo(Action.Play)
        // The person paused; a download next door, or a buffering, makes the player ready again.
        assertThat(autoplay.decide(isDisplayed = true, isReady = false, isPlaying = false)).isEqualTo(Action.None)
        assertThat(autoplay.decide(isDisplayed = true, isReady = true, isPlaying = false)).isEqualTo(Action.None)
    }

    @Test
    fun `leaving pauses, and coming back plays again`() {
        val autoplay = VideoAutoplay(autoplay = true)
        autoplay.onDisplayedChange(true)
        autoplay.decide(isDisplayed = true, isReady = true, isPlaying = false)
        autoplay.onDisplayedChange(false)
        assertThat(autoplay.decide(isDisplayed = false, isReady = true, isPlaying = true)).isEqualTo(Action.Pause)
        autoplay.onDisplayedChange(true)
        assertThat(autoplay.decide(isDisplayed = true, isReady = true, isPlaying = false)).isEqualTo(Action.Play)
    }

    @Test
    fun `without autoplay nothing starts by itself`() {
        val autoplay = VideoAutoplay(autoplay = false)
        autoplay.onDisplayedChange(true)
        assertThat(autoplay.decide(isDisplayed = true, isReady = true, isPlaying = false)).isEqualTo(Action.None)
    }

    @Test
    fun `the big play button stands before the first frame and after the end`() {
        assertThat(VideoAutoplay.showsBigPlay(isPlaying = false, progressMillis = 0, durationMillis = 0)).isTrue()
        assertThat(VideoAutoplay.showsBigPlay(isPlaying = false, progressMillis = 0, durationMillis = 42_000)).isTrue()
        assertThat(VideoAutoplay.showsBigPlay(isPlaying = false, progressMillis = 42_000, durationMillis = 42_000)).isTrue()
        assertThat(VideoAutoplay.showsBigPlay(isPlaying = false, progressMillis = 10_000, durationMillis = 42_000)).isFalse()
        assertThat(VideoAutoplay.showsBigPlay(isPlaying = true, progressMillis = 0, durationMillis = 42_000)).isFalse()
    }
}
