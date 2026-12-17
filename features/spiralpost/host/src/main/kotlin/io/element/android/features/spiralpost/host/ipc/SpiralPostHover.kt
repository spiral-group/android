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
 * A screen reader's finger exploring a post (TalkBack's touch exploration): one hover the main process forwards, as plain values, in the
 * coordinates of the post's window. Never a touch: it presses nothing, and the main process counts none of it as the reader's touch. Its own
 * parcel and its own check ([SpiralPostWire.isHover]), so a hover can never be taken for a touch on either side.
 */
@Parcelize
class SpiralPostHover(
    val eventTime: Long,
    val action: Int,
    val x: Float,
    val y: Float,
) : Parcelable {
    /** The event `:posts` dispatches into the post's window: one finger, no button, from the touch screen; the caller recycles it. */
    fun toMotionEvent(): MotionEvent {
        val properties = MotionEvent.PointerProperties().also {
            it.id = 0
            it.toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coordinates = MotionEvent.PointerCoords().also {
            it.x = x
            it.y = y
        }
        return MotionEvent.obtain(
            eventTime,
            eventTime,
            action,
            1,
            arrayOf(properties),
            arrayOf(coordinates),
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
        /** [event]'s first pointer as it stands now, in its own view's coordinates. */
        fun of(event: MotionEvent) = SpiralPostHover(eventTime = event.eventTime, action = event.actionMasked, x = event.x, y = event.y)
    }
}
