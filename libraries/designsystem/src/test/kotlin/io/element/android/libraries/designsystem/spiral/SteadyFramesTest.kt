/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The cold start's hand-off waits for the frames to come on time, as iOS's does (cold-start-research.md § 4). */
class SteadyFramesTest {
    private val frame = 16_666_667L

    private fun SteadyFrames.at(vararg millis: Long): List<Boolean> = millis.map { onFrame(it * 1_000_000) }

    @Test
    fun `three frames in a row on time end the wait`() {
        assertThat(SteadyFrames(frame).at(0, 17, 33, 50)).containsExactly(false, false, false, true).inOrder()
    }

    @Test
    fun `a late frame starts the count again`() {
        assertThat(SteadyFrames(frame).at(0, 17, 33, 83, 100, 117, 133)).containsExactly(false, false, false, false, false, false, true).inOrder()
    }

    @Test
    fun `frames that never steady end the wait at half a second`() {
        val late = (0L..600L step 50).toList().toLongArray()
        val ends = SteadyFrames(frame).at(*late)
        assertThat(ends.indexOf(true)).isEqualTo(10)
    }

    @Test
    fun `a 120 Hz panel that hands out frames at 60 is on time, not a half-second wait`() {
        val at120Hz = 8_333_333L
        assertThat(SteadyFrames(at120Hz).at(0, 17, 33, 50)).containsExactly(false, false, false, true).inOrder()
    }
}
