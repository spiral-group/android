/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.view.MotionEvent
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouchBudget
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import org.junit.Test

/** A touch at (100, 200) with [count] pointers, ids 0 up. */
fun aTouch(
    action: Int = MotionEvent.ACTION_DOWN,
    count: Int = 1,
    downTime: Long = 1_000,
    eventTime: Long = downTime,
    ids: IntArray = IntArray(count) { it },
    toolTypes: IntArray = IntArray(count) { MotionEvent.TOOL_TYPE_FINGER },
    x: FloatArray = FloatArray(count) { 100f + it },
    y: FloatArray = FloatArray(count) { 200f },
    pressure: FloatArray = FloatArray(count) { 1f },
    size: FloatArray = FloatArray(count) { 0.1f },
) = SpiralPostTouch(downTime, eventTime, action, ids, toolTypes, x, y, pressure, size)

/** A screen reader's finger hovering at (100, 200). */
fun aHover(action: Int = MotionEvent.ACTION_HOVER_MOVE, eventTime: Long = 1_000, x: Float = 100f, y: Float = 200f) = SpiralPostHover(eventTime, action, x, y)

class SpiralPostTouchWireTest {
    private fun pointer(masked: Int, index: Int) = masked or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    @Test
    fun `a touch a screen could make passes`() {
        val touches = listOf(
            aTouch(),
            aTouch(MotionEvent.ACTION_MOVE, eventTime = 1_016),
            aTouch(MotionEvent.ACTION_UP, eventTime = 1_100),
            aTouch(MotionEvent.ACTION_CANCEL),
            aTouch(pointer(MotionEvent.ACTION_POINTER_DOWN, 1), count = 2),
            aTouch(pointer(MotionEvent.ACTION_POINTER_UP, 0), count = 2),
            aTouch(MotionEvent.ACTION_MOVE, count = SpiralPostWire.MAX_POINTERS),
            aTouch(MotionEvent.ACTION_MOVE, ids = intArrayOf(31)),
            aTouch(MotionEvent.ACTION_MOVE, x = floatArrayOf(-40f), y = floatArrayOf(SpiralPostWire.MAX_COORDINATE)),
            aTouch(toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_STYLUS)),
            aTouch(MotionEvent.ACTION_UP, eventTime = 1_000 + SpiralPostWire.MAX_GESTURE_MILLIS),
        )
        for (touch in touches) assertWithMessage("action ${touch.action}, ${touch.pointerIds.size}").that(SpiralPostWire.isTouch(touch)).isTrue()
    }

    @Test
    fun `a malformed or oversized touch is refused`() {
        val refused = mapOf(
            "no pointer" to aTouch(MotionEvent.ACTION_MOVE, count = 0),
            "too many pointers" to aTouch(MotionEvent.ACTION_MOVE, count = SpiralPostWire.MAX_POINTERS + 1),
            "a thousand pointers" to aTouch(MotionEvent.ACTION_MOVE, count = 1_000),
            "x shorter" to aTouch(MotionEvent.ACTION_MOVE, count = 2, x = floatArrayOf(1f)),
            "y longer" to aTouch(MotionEvent.ACTION_MOVE, y = floatArrayOf(1f, 2f)),
            "tool types shorter" to aTouch(MotionEvent.ACTION_MOVE, count = 2, toolTypes = intArrayOf(1)),
            "pressure missing" to aTouch(MotionEvent.ACTION_MOVE, pressure = floatArrayOf()),
            "size longer" to aTouch(MotionEvent.ACTION_MOVE, size = floatArrayOf(0f, 0f)),
            "twice the same id" to aTouch(MotionEvent.ACTION_MOVE, count = 2, ids = intArrayOf(3, 3)),
            "an id past 31" to aTouch(MotionEvent.ACTION_MOVE, ids = intArrayOf(32)),
            "a negative id" to aTouch(MotionEvent.ACTION_MOVE, ids = intArrayOf(-1)),
            "an unknown tool" to aTouch(toolTypes = intArrayOf(9)),
            "hover" to aTouch(MotionEvent.ACTION_HOVER_MOVE),
            "scroll" to aTouch(MotionEvent.ACTION_SCROLL),
            "an unknown action" to aTouch(42),
            "stray high bits" to aTouch(MotionEvent.ACTION_MOVE or 0x10000),
            "a down with two pointers" to aTouch(MotionEvent.ACTION_DOWN, count = 2),
            "a move with a pointer index" to aTouch(pointer(MotionEvent.ACTION_MOVE, 1), count = 2),
            "a pointer down past the last" to aTouch(pointer(MotionEvent.ACTION_POINTER_DOWN, 2), count = 2),
            "x not a number" to aTouch(x = floatArrayOf(Float.NaN)),
            "y infinite" to aTouch(y = floatArrayOf(Float.POSITIVE_INFINITY)),
            "x far away" to aTouch(x = floatArrayOf(SpiralPostWire.MAX_COORDINATE + 1)),
            "y far up" to aTouch(y = floatArrayOf(-SpiralPostWire.MAX_COORDINATE - 1)),
            "negative pressure" to aTouch(pressure = floatArrayOf(-0.5f)),
            "pressure not a number" to aTouch(pressure = floatArrayOf(Float.NaN)),
            "a size past reason" to aTouch(size = floatArrayOf(1_000f)),
            "before its down" to aTouch(MotionEvent.ACTION_MOVE, downTime = 1_000, eventTime = 999),
            "a negative down time" to aTouch(downTime = -1),
            "an up with two pointers" to aTouch(MotionEvent.ACTION_UP, count = 2),
            "a gesture longer than any finger's" to aTouch(MotionEvent.ACTION_MOVE, eventTime = 1_000 + SpiralPostWire.MAX_GESTURE_MILLIS + 1),
        )
        for ((why, touch) in refused) assertWithMessage(why).that(SpiralPostWire.isTouch(touch)).isFalse()
    }

    @Test
    fun `a hover a screen reader's finger could make passes, and nothing else does`() {
        for (action in listOf(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT)) {
            assertWithMessage("action $action").that(SpiralPostWire.isHover(aHover(action))).isTrue()
        }
        assertThat(SpiralPostWire.isHover(aHover(x = -40f, y = SpiralPostWire.MAX_COORDINATE))).isTrue()
        val refused = mapOf(
            "a down" to aHover(MotionEvent.ACTION_DOWN),
            "an up" to aHover(MotionEvent.ACTION_UP),
            "a move" to aHover(MotionEvent.ACTION_MOVE),
            "a cancel" to aHover(MotionEvent.ACTION_CANCEL),
            "a second finger" to aHover(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)),
            "a hover with a pointer index" to aHover(MotionEvent.ACTION_HOVER_MOVE or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)),
            "a button press" to aHover(MotionEvent.ACTION_BUTTON_PRESS),
            "scroll" to aHover(MotionEvent.ACTION_SCROLL),
            "an unknown action" to aHover(42),
            "x not a number" to aHover(x = Float.NaN),
            "y infinite" to aHover(y = Float.NEGATIVE_INFINITY),
            "x far away" to aHover(x = SpiralPostWire.MAX_COORDINATE + 1),
            "a negative time" to aHover(eventTime = -1),
        )
        for ((why, hover) in refused) assertWithMessage(why).that(SpiralPostWire.isHover(hover)).isFalse()
    }

    @Test
    fun `a slot takes a finger's moves, drops a flood of them, and never drops an up within a person's rate`() {
        var now = 0L
        val budget = SpiralPostTouchBudget { now }
        assertThat(budget.take(MotionEvent.ACTION_DOWN)).isTrue()
        repeat(SpiralPostTouchBudget.MAX_MOVES_PER_SECOND) { assertThat(budget.take(MotionEvent.ACTION_MOVE)).isTrue() }
        // Past a frame's worth a second, moves are not a person's
        assertThat(budget.take(MotionEvent.ACTION_MOVE)).isFalse()
        // The finger lifts: its up still goes
        assertThat(budget.take(MotionEvent.ACTION_UP)).isTrue()
        // Everything has a ceiling too
        val taken = (0 until SpiralPostTouchBudget.MAX_PER_SECOND).count { budget.take(MotionEvent.ACTION_DOWN) }
        assertThat(taken).isEqualTo(SpiralPostTouchBudget.MAX_PER_SECOND - SpiralPostTouchBudget.MAX_MOVES_PER_SECOND - 2)
        assertThat(budget.take(MotionEvent.ACTION_CANCEL)).isFalse()
        // A second later the window is new
        now += SpiralPostTouchBudget.WINDOW_MILLIS
        assertThat(budget.take(MotionEvent.ACTION_MOVE)).isTrue()
    }
}
