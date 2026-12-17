/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package md.spiral.benchmark.timeline

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

private const val MS = 1_000_000L

/**
 * [OpeningWindow] over made-up main-thread slices. It runs with the benchmarks (a com.android.test module has no JVM tests):
 * `am instrument -w -e class md.spiral.benchmark.timeline.OpeningWindowTest …`, no app needed.
 */
@RunWith(AndroidJUnit4::class)
class OpeningWindowTest {
    private fun tap(atMs: Long) = TraceSlice("dispatchInputEvent MotionEvent UP deviceId=1", atMs * MS, MS / 2)
    private fun frame(atMs: Long, ms: Double) = TraceSlice("Choreographer#doFrame 1", atMs * MS, (ms * MS).toLong())

    @Test
    fun theWindowRunsFromTheTapToTheEndOfTheLastFrame() {
        val slices = listOf(tap(100), frame(110, 4.0), frame(126, 20.0), frame(160, 8.0), frame(250, 2.0))
        assertEquals(152 * MS, OpeningWindow.settledNanos(slices))
    }

    @Test
    fun framesBeforeTheTapDontCount() {
        val slices = listOf(frame(20, 30.0), tap(100), frame(110, 4.0))
        assertEquals(14 * MS, OpeningWindow.settledNanos(slices))
    }

    @Test
    fun emptyFramesNeitherExtendNorBreakTheWindow() {
        // Idle vsync callbacks of 10 µs, 80 ms apart, after the last real frame and across a pause of real frames
        val slices = listOf(tap(100), frame(110, 10.0), frame(190, 0.01), frame(205, 6.0), frame(285, 0.01), frame(365, 0.01))
        assertEquals(111 * MS, OpeningWindow.settledNanos(slices))
    }

    @Test
    fun theLastUpEventIsTheTap() {
        val slices = listOf(tap(10), frame(20, 5.0), tap(100), frame(110, 5.0))
        assertEquals(15 * MS, OpeningWindow.settledNanos(slices))
    }

    @Test
    fun noTapFails() {
        assertThrows(IllegalStateException::class.java) { OpeningWindow.settledNanos(listOf(frame(110, 5.0))) }
    }

    @Test
    fun noFrameAfterTheTapFails() {
        assertThrows(IllegalStateException::class.java) { OpeningWindow.settledNanos(listOf(frame(50, 5.0), tap(100))) }
    }

    @Test
    fun aLoadingViewLongerThanTheGapFailsInsteadOfEndingTheWindow() {
        // The loading view settles at 140 ms; the room's frames come 160 ms later, still inside the measured block
        val slices = listOf(tap(100), frame(110, 10.0), frame(130, 10.0), frame(300, 20.0), frame(330, 6.0))
        assertThrows(IllegalStateException::class.java) { OpeningWindow.settledNanos(slices) }
    }
}
