/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package md.spiral.benchmark.timeline

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.traceprocessor.TraceProcessor

/**
 * G6 (W3 § 18): opening a room, read from the app's main thread in the trace, since the app marks nothing of its own.
 * `openSettledMs` is [OpeningWindow.settledNanos] of the measured block, which holds one tap and waits for the room's first
 * message bubble.
 */
@OptIn(ExperimentalMetricApi::class)
class OpenRoomMetric : TraceMetric() {
    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> {
        val slices = traceSession.query(
            """
            SELECT slice.name AS name, slice.ts AS ts, slice.dur AS dur
            FROM slice
            JOIN thread_track ON slice.track_id = thread_track.id
            JOIN thread USING (utid)
            JOIN process USING (upid)
            WHERE process.name = '${captureInfo.targetPackageName}' AND thread.tid = process.pid
              AND (slice.name LIKE 'dispatchInputEvent MotionEvent UP%' OR slice.name LIKE 'Choreographer#doFrame%')
            ORDER BY slice.ts
            """.trimIndent()
        ).map { TraceSlice(it.string("name"), it.long("ts"), it.long("dur")) }.toList()
        return listOf(Measurement("openSettledMs", OpeningWindow.settledNanos(slices) / 1e6))
    }
}

/** A slice of the app's main thread: an input event or a frame. */
internal data class TraceSlice(val name: String, val start: Long, val duration: Long) {
    val end get() = start + duration
}

/**
 * From the tap (the main thread's handling of its UP event) to the end of the last frame that did work in the measured block:
 * the room composed, its rows in and the navigation's animation over. It includes that animation, so it is an upper bound of
 * W3's "first full frame".
 *
 * The measured block ends once the room's first message bubble is on screen, so the frame that drew it is among the slices. The
 * window has to be one burst of frames: a pause of [SETTLED_GAP_NS] without frame work means the screen stood still in between
 * (the room's loading view, say) and the frames after it are the room's, so the iteration fails rather than report the end of
 * the loading view as the room's.
 */
internal object OpeningWindow {
    /** Frames closer than this belong to one opening. */
    const val SETTLED_GAP_NS = 100_000_000L

    /** A frame shorter than this did no work (an idle vsync callback): it neither extends nor breaks the opening. */
    const val EMPTY_FRAME_NS = 500_000L

    fun settledNanos(slices: List<TraceSlice>): Long {
        val tap = slices.lastOrNull { it.name.startsWith("dispatchInputEvent") } ?: error("the trace has no UP event on the main thread")
        val frames = slices.filter { it.name.startsWith("Choreographer#doFrame") && it.start >= tap.start && it.duration >= EMPTY_FRAME_NS }
        check(frames.isNotEmpty()) { "no frame after the tap" }
        var end = frames.first().end
        for (frame in frames.drop(1)) {
            check(frame.start - end < SETTLED_GAP_NS) {
                "the main thread drew nothing for ${(frame.start - end) / 1_000_000} ms before more frames came (a loading view?)"
            }
            end = maxOf(end, frame.end)
        }
        return end - tap.start
    }
}
