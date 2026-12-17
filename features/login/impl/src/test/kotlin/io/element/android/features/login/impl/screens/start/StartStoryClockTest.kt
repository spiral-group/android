/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import com.google.common.truth.Truth.assertThat
import io.element.android.features.login.impl.screens.start.StartStoryClock.PauseReason
import org.junit.Test

class StartStoryClockTest {
    private val clock = StartStoryClock()

    @Test
    fun `a slide takes 80 ticks of 50 ms, 4 s`() {
        assertThat(StartStoryClock.TICK.inWholeMilliseconds).isEqualTo(50)
        assertThat(StartStoryClock.SLIDE.inWholeMilliseconds).isEqualTo(4000)
        repeat(79) { assertThat(clock.tick()).isFalse() }
        assertThat(clock.progress).isLessThan(1f)
        assertThat(clock.tick()).isTrue()
        assertThat(clock.progress).isEqualTo(1f)
    }

    @Test
    fun `it never goes past the end`() {
        repeat(200) { clock.tick() }
        assertThat(clock.progress).isEqualTo(1f)
    }

    @Test
    fun `a new slide starts from nothing`() {
        repeat(40) { clock.tick() }
        assertThat(clock.progress).isEqualTo(0.5f)
        clock.restart()
        assertThat(clock.progress).isEqualTo(0f)
    }

    @Test
    fun `each reason stops it where it is`() {
        PauseReason.entries.forEach { reason ->
            clock.restart()
            repeat(40) { clock.tick() }
            clock.setPaused(reason, true)
            repeat(200) { assertThat(clock.tick()).isFalse() }
            assertThat(clock.progress).isEqualTo(0.5f)
            clock.setPaused(reason, false)
            repeat(39) { assertThat(clock.tick()).isFalse() }
            assertThat(clock.tick()).isTrue()
        }
    }

    @Test
    fun `it goes on only without any reason`() {
        clock.setPaused(PauseReason.Touch, true)
        clock.setPaused(PauseReason.ScreenReader, true)
        clock.setPaused(PauseReason.Touch, false)
        clock.tick()
        assertThat(clock.progress).isEqualTo(0f)
        clock.setPaused(PauseReason.ScreenReader, false)
        clock.tick()
        assertThat(clock.progress).isGreaterThan(0f)
    }

    @Test
    fun `the same reason given twice is one`() {
        clock.setPaused(PauseReason.Touch, true)
        clock.setPaused(PauseReason.Touch, true)
        clock.setPaused(PauseReason.Touch, false)
        clock.tick()
        assertThat(clock.progress).isGreaterThan(0f)
    }
}
