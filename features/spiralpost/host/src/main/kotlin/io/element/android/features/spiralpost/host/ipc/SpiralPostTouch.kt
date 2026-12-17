/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.ipc

import android.os.Parcelable
import android.view.InputDevice
import android.view.MotionEvent
import kotlinx.parcelize.Parcelize

/**
 * One touch the main process forwards to a post (AD68 (1), I1b § 5): a `MotionEvent` as plain typed values, its current sample only, in
 * the coordinates of the post's window (the row or viewer it fills). Never a `MotionEvent` parcel: `:posts` builds its own from values it
 * has checked ([SpiralPostWire.isTouch]), so nothing but these numbers crosses. [action] is `MotionEvent.getAction()`, the masked action
 * with its pointer index; [pointerIds], [toolTypes], [x], [y], [pressure] and [size] hold one entry per pointer, in the event's order.
 */
@Parcelize
class SpiralPostTouch(
    val downTime: Long,
    val eventTime: Long,
    val action: Int,
    val pointerIds: IntArray,
    val toolTypes: IntArray,
    val x: FloatArray,
    val y: FloatArray,
    val pressure: FloatArray,
    val size: FloatArray,
) : Parcelable {
    val actionMasked: Int get() = action and MotionEvent.ACTION_MASK

    val actionIndex: Int get() = action and MotionEvent.ACTION_POINTER_INDEX_MASK shr MotionEvent.ACTION_POINTER_INDEX_SHIFT

    /** This touch's gesture ended here instead: the same pointers, where they are now, cancelled ([at] the event's time, by default). */
    fun cancelled(at: Long = eventTime) = SpiralPostTouch(downTime, at, MotionEvent.ACTION_CANCEL, pointerIds, toolTypes, x, y, pressure, size)

    /** The event `:posts` dispatches into the post's window; the caller recycles it. */
    fun toMotionEvent(): MotionEvent {
        val count = pointerIds.size
        val properties = Array(count) { i ->
            MotionEvent.PointerProperties().also {
                it.id = pointerIds[i]
                it.toolType = toolTypes[i]
            }
        }
        val coordinates = Array(count) { i ->
            MotionEvent.PointerCoords().also {
                it.x = x[i]
                it.y = y[i]
                it.pressure = pressure[i]
                it.size = size[i]
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            count,
            properties,
            coordinates,
            // No modifier key or button crosses: a forwarded touch is a finger's, whatever the main process says
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
    }

    companion object {
        /** [event] as it stands now, in its own view's coordinates; its history (the samples batched since the last frame) is left out. */
        fun of(event: MotionEvent): SpiralPostTouch {
            val count = event.pointerCount
            return SpiralPostTouch(
                downTime = event.downTime,
                eventTime = event.eventTime,
                action = event.action,
                pointerIds = IntArray(count) { event.getPointerId(it) },
                toolTypes = IntArray(count) { event.getToolType(it) },
                x = FloatArray(count) { event.getX(it) },
                y = FloatArray(count) { event.getY(it) },
                pressure = FloatArray(count) { event.getPressure(it) },
                size = FloatArray(count) { event.getSize(it) },
            )
        }
    }
}

/**
 * How many touches `:posts` takes for one slot (AD68 (1)): a finger's moves come once a frame, so more than [MAX_MOVES_PER_SECOND] are
 * not a person's and are dropped; a down, an up or a cancel is dropped only past [MAX_PER_SECOND] of everything. Thread-safe: Binder's
 * threads ask it.
 */
class SpiralPostTouchBudget(private val nowMillis: () -> Long) {
    private var windowStart = Long.MIN_VALUE
    private var moves = 0
    private var all = 0

    @Synchronized
    fun take(actionMasked: Int): Boolean {
        val now = nowMillis()
        if (windowStart == Long.MIN_VALUE || now - windowStart >= WINDOW_MILLIS || now < windowStart) {
            windowStart = now
            moves = 0
            all = 0
        }
        if (all >= MAX_PER_SECOND) return false
        if (actionMasked == MotionEvent.ACTION_MOVE) {
            if (moves >= MAX_MOVES_PER_SECOND) return false
            moves++
        }
        all++
        return true
    }

    companion object {
        const val WINDOW_MILLIS = 1_000L
        const val MAX_MOVES_PER_SECOND = 240
        const val MAX_PER_SECOND = 360
    }
}
