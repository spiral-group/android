/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.view.MotionEvent
import kotlin.math.abs

/**
 * The gesture a post's row forwards (AD68 (1), I1b § 5, W9 § 8.9): the host owns every touch on a post and sends a copy to its app. A gesture
 * is forwarded only if its down went (the app showed and was ready then); the rest of it follows, an `ACTION_CANCEL` included when the list
 * takes it. The row's main-thread state; pure, so its rule is tested without a view.
 *
 * Who keeps a drag: a vertical one is the list's, taken the normal way past its slop. A sideways one is the post's: past [slop], more
 * sideways than down, the row holds its parents still for it ([isSideways]), before a row's own sideways swipe (reply, three slops) can
 * take it. The page's [claim] holds them too; a gesture is held once either way.
 */
internal class SpiralPostGesture(private val slop: Float) {
    // The down time of the gesture being forwarded; none between gestures, and for one whose down didn't go
    private var current: Long? = null
    private var isHeld = false
    private var downX = 0f
    private var downY = 0f

    /**
     * An event on the row at ([x], [y]), its first pointer. [forward] sends it to the app and says whether it went. A later event of the
     * gesture that doesn't go (the app stopped showing, the timeline went away) ends the gesture: the app is sent [cancel] instead, once,
     * so its page never waits for an end. What became of the event: [Outcome.Passed] is left to whatever is under the row.
     */
    fun onEvent(actionMasked: Int, downTime: Long, x: Float, y: Float, forward: () -> Boolean, cancel: () -> Unit): Outcome {
        if (actionMasked == MotionEvent.ACTION_DOWN) {
            isHeld = false
            downX = x
            downY = y
            current = downTime.takeIf { forward() }
            return if (current != null) Outcome.Went else Outcome.Passed
        }
        if (current != downTime) return Outcome.Passed
        val went = forward()
        if (!went && actionMasked != MotionEvent.ACTION_CANCEL) cancel()
        if (!went || actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_CANCEL) {
            current = null
            isHeld = false
        }
        return if (went) Outcome.Went else Outcome.Ended
    }

    /** The forwarded gesture ends here (a hold took it for the message's actions, and the app heard its cancel): nothing more of it goes. */
    fun end() {
        current = null
        isHeld = false
    }

    /** What became of an event on the row. */
    enum class Outcome {
        /** Not the forwarded gesture's: left to what is under the row. */
        Passed,

        /** Forwarded to the app. */
        Went,

        /** The forwarded gesture's, refused: the app was sent a cancel, and the gesture ends with it. The row keeps the event. */
        Ended,
    }

    /** The forwarded gesture's first pointer is at ([x], [y]): whether it just turned sideways, and the row now holds its parents still (once). */
    fun isSideways(x: Float, y: Float): Boolean {
        if (current == null || isHeld) return false
        val sideways = abs(x - downX)
        if (sideways <= slop || sideways <= abs(y - downY)) return false
        isHeld = true
        return true
    }

    /** The app claims the gesture that went down at [downTime]: whether the row now holds its parents still (once, for that gesture only). */
    fun claim(downTime: Long): Boolean {
        if (current != downTime || isHeld) return false
        isHeld = true
        return true
    }
}
