/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.view.MotionEvent
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.impl.surface.SpiralPostGesture.Outcome
import org.junit.Test

/** The row's gesture rule (AD68 (1)): what it forwards, what it keeps, and which claim holds the list still. */
class SpiralPostGestureTest {
    private val gesture = SpiralPostGesture(slop = SLOP)
    private val sent = mutableListOf<Int>()
    private var cancels = 0

    private fun event(action: Int, downTime: Long, goes: Boolean = true) = gesture.onEvent(
        actionMasked = action,
        downTime = downTime,
        x = 0f,
        y = 0f,
        forward = {
            if (goes) sent += action
            goes
        },
        cancel = { cancels++ },
    )

    private fun SpiralPostGesture.down(downTime: Long, x: Float, y: Float, goes: Boolean = true) =
        onEvent(MotionEvent.ACTION_DOWN, downTime, x, y, forward = { goes }, cancel = {})

    @Test
    fun `a gesture whose down went is forwarded to its end, a cancel included`() {
        assertThat(event(MotionEvent.ACTION_DOWN, 1)).isEqualTo(Outcome.Went)
        assertThat(event(MotionEvent.ACTION_MOVE, 1)).isEqualTo(Outcome.Went)
        assertThat(event(MotionEvent.ACTION_CANCEL, 1)).isEqualTo(Outcome.Went)
        assertThat(sent).containsExactly(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL).inOrder()
        // Ended: a late event of it goes nowhere
        assertThat(event(MotionEvent.ACTION_MOVE, 1)).isEqualTo(Outcome.Passed)
        assertThat(sent).hasSize(3)
        assertThat(cancels).isEqualTo(0)
    }

    @Test
    fun `a gesture whose down didn't go (a card) is left to what is under the row`() {
        assertThat(event(MotionEvent.ACTION_DOWN, 1, goes = false)).isEqualTo(Outcome.Passed)
        assertThat(event(MotionEvent.ACTION_MOVE, 1)).isEqualTo(Outcome.Passed)
        assertThat(event(MotionEvent.ACTION_UP, 1)).isEqualTo(Outcome.Passed)
        assertThat(sent).isEmpty()
        assertThat(cancels).isEqualTo(0)
    }

    @Test
    fun `an app that stops mid-gesture is sent one cancel, then nothing more of it`() {
        event(MotionEvent.ACTION_DOWN, 1)
        // Refused (the app went away, the viewer closed): the row keeps the event, and the app's page hears its gesture end
        assertThat(event(MotionEvent.ACTION_MOVE, 1, goes = false)).isEqualTo(Outcome.Ended)
        assertThat(cancels).isEqualTo(1)
        assertThat(event(MotionEvent.ACTION_MOVE, 1)).isEqualTo(Outcome.Passed)
        assertThat(event(MotionEvent.ACTION_UP, 1)).isEqualTo(Outcome.Passed)
        assertThat(sent).containsExactly(MotionEvent.ACTION_DOWN)
        assertThat(cancels).isEqualTo(1)
    }

    @Test
    fun `a refused end of a gesture is a cancel too, and a refused cancel isn't sent again`() {
        event(MotionEvent.ACTION_DOWN, 1)
        assertThat(event(MotionEvent.ACTION_UP, 1, goes = false)).isEqualTo(Outcome.Ended)
        assertThat(cancels).isEqualTo(1)
        event(MotionEvent.ACTION_DOWN, 2)
        assertThat(event(MotionEvent.ACTION_CANCEL, 2, goes = false)).isEqualTo(Outcome.Ended)
        assertThat(cancels).isEqualTo(1)
    }

    @Test
    fun `a claim holds the list for the gesture going on, once, and never for another`() {
        // No gesture: nothing to hold
        assertThat(gesture.claim(1)).isFalse()
        event(MotionEvent.ACTION_DOWN, 1)
        // A claim naming another gesture (an older one, arriving late)
        assertThat(gesture.claim(0)).isFalse()
        assertThat(gesture.claim(1)).isTrue()
        assertThat(gesture.claim(1)).isFalse()
        event(MotionEvent.ACTION_UP, 1)
        // The gesture ended: its late claim holds nothing, nor does it carry to the next one
        assertThat(gesture.claim(1)).isFalse()
        event(MotionEvent.ACTION_DOWN, 2)
        assertThat(gesture.claim(1)).isFalse()
        assertThat(gesture.claim(2)).isTrue()
    }

    @Test
    fun `a drag that turns sideways first is the post's, held once before a row's swipe takes it`() {
        gesture.down(1, 100f, 100f)
        // Within the slop, or more down than sideways: the list's to take
        assertThat(gesture.isSideways(100f + SLOP, 100f)).isFalse()
        assertThat(gesture.isSideways(100f + SLOP + 1, 100f + SLOP + 2)).isFalse()
        // Past the slop, more sideways than down, either way
        assertThat(gesture.isSideways(100f - SLOP - 1, 100f + SLOP)).isTrue()
        // Once: the parents are held already
        assertThat(gesture.isSideways(100f - 3 * SLOP, 100f)).isFalse()
        // And the page's claim of the same gesture holds nothing more
        assertThat(gesture.claim(1)).isFalse()
        gesture.onEvent(MotionEvent.ACTION_UP, 1, 0f, 0f, forward = { true }, cancel = {})
        assertThat(gesture.isSideways(100f + 3 * SLOP, 100f)).isFalse()
    }

    @Test
    fun `a gesture the page claimed isn't held again when it turns sideways, and one not forwarded never is`() {
        gesture.down(1, 0f, 0f)
        assertThat(gesture.claim(1)).isTrue()
        assertThat(gesture.isSideways(3 * SLOP, 0f)).isFalse()
        gesture.down(2, 0f, 0f, goes = false)
        assertThat(gesture.isSideways(3 * SLOP, 0f)).isFalse()
    }

    @Test
    fun `a gesture whose down didn't go can't be claimed`() {
        event(MotionEvent.ACTION_DOWN, 1, goes = false)
        assertThat(gesture.claim(1)).isFalse()
    }

    private companion object {
        const val SLOP = 8f
    }
}
