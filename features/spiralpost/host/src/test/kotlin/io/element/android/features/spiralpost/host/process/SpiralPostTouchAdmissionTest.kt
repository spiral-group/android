/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.aHover
import io.element.android.features.spiralpost.host.aTouch
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouchBudget
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import org.junit.Test

/** Which forwarded touches `:posts` takes (AD68 (1)): the service's guards, on Binder's thread and then on its main thread. */
class SpiralPostTouchAdmissionTest {
    private var now = 0L
    private val admission = SpiralPostTouchAdmission { now }

    @Test
    fun `a touch arrives only for a real slot and mount, well formed`() {
        assertThat(admission.arrives(0, 1, aTouch())).isTrue()
        assertThat(admission.arrives(-1, 1, aTouch())).isFalse()
        assertThat(admission.arrives(SpiralPostWire.MAX_SLOTS, 1, aTouch())).isFalse()
        // No mount was ever bound under generation 0
        assertThat(admission.arrives(0, SpiralPostMountState.NONE, aTouch())).isFalse()
        assertThat(admission.arrives(0, -5, aTouch())).isFalse()
        assertThat(admission.arrives(0, 1, null)).isFalse()
        assertThat(admission.arrives(0, 1, aTouch(MotionEvent.ACTION_MOVE, count = 0))).isFalse()
    }

    @Test
    fun `each slot has its own budget, and a flood is dropped before the main thread`() {
        repeat(SpiralPostTouchBudget.MAX_MOVES_PER_SECOND) { assertThat(admission.arrives(0, 1, aTouch(MotionEvent.ACTION_MOVE))).isTrue() }
        assertThat(admission.arrives(0, 1, aTouch(MotionEvent.ACTION_MOVE))).isFalse()
        // Another slot's post isn't starved by this one's flood
        assertThat(admission.arrives(1, 1, aTouch(MotionEvent.ACTION_MOVE))).isTrue()
        now += SpiralPostTouchBudget.WINDOW_MILLIS
        assertThat(admission.arrives(0, 1, aTouch(MotionEvent.ACTION_MOVE))).isTrue()
    }

    @Test
    fun `a hover arrives only for a real slot and mount, well formed, within a budget of its own`() {
        assertThat(admission.hoverArrives(0, 1, aHover())).isTrue()
        assertThat(admission.hoverArrives(-1, 1, aHover())).isFalse()
        assertThat(admission.hoverArrives(0, SpiralPostMountState.NONE, aHover())).isFalse()
        assertThat(admission.hoverArrives(0, 1, null)).isFalse()
        assertThat(admission.hoverArrives(0, 1, aHover(MotionEvent.ACTION_DOWN))).isFalse()
        // Its flood starves no touch of the same slot
        repeat(SpiralPostTouchBudget.MAX_MOVES_PER_SECOND - 1) { assertThat(admission.hoverArrives(0, 1, aHover())).isTrue() }
        assertThat(admission.hoverArrives(0, 1, aHover())).isFalse()
        assertThat(admission.arrives(0, 1, aTouch(MotionEvent.ACTION_MOVE))).isTrue()
        now += SpiralPostTouchBudget.WINDOW_MILLIS
        assertThat(admission.hoverArrives(0, 1, aHover())).isTrue()
    }

    @Test
    fun `a screen reader sees a page only while a post is bound there, has drawn for the app, is shown and answers`() {
        assertThat(SpiralPostTouchAdmission.exposes(bound = 3, drawn = 3, isShown = true, isHung = false)).isTrue()
        assertThat(SpiralPostTouchAdmission.exposes(bound = SpiralPostMountState.NONE, drawn = SpiralPostMountState.NONE, isShown = true, isHung = false))
            .isFalse()
        // Bound but not drawn yet, or drawn as the mount before: its cover still hides it
        assertThat(SpiralPostTouchAdmission.exposes(bound = 3, drawn = SpiralPostMountState.NONE, isShown = true, isHung = false)).isFalse()
        assertThat(SpiralPostTouchAdmission.exposes(bound = 3, drawn = 2, isShown = true, isHung = false)).isFalse()
        assertThat(SpiralPostTouchAdmission.exposes(bound = 3, drawn = 3, isShown = false, isHung = false)).isFalse()
        assertThat(SpiralPostTouchAdmission.exposes(bound = 3, drawn = 3, isShown = true, isHung = true)).isFalse()
    }

    private fun readerAction(
        action: Int,
        bound: Long = 3,
        isShown: Boolean = true,
        isHung: Boolean = false,
        isLive: Boolean = true,
        isTouchExploring: Boolean = false,
        isOnReaderFocus: Boolean = false,
    ) = SpiralPostTouchAdmission.readerAction(
        action,
        isTouchExploring = isTouchExploring,
        isOnReaderFocus = isOnReaderFocus,
        isLive = isLive,
        bound = bound,
        isShown = isShown,
        isHung = isHung,
    )

    @Test
    fun `a scroll under TalkBack counts only on the node the reader is on, any scroll of Switch Access or Voice Access counts`() {
        val scrolls = listOf(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        for (scroll in scrolls) {
            // TalkBack scrolling the page on as it reads (a swipe's or «read from top»'s auto-scroll): a reach, never the person's touch
            assertThat(readerAction(scroll, isTouchExploring = true)).isEqualTo(ReaderAction(reaches = true, activates = false))
            // A swipe up or down on the slider the reader is on: the person's
            assertThat(readerAction(scroll, isTouchExploring = true, isOnReaderFocus = true).activates).isTrue()
            // Switch Access and Voice Access move no reader's focus: their scroll is the person's wherever it lands
            assertThat(readerAction(scroll, isTouchExploring = false).activates).isTrue()
        }
        // TalkBack's double-tap, its double-tap and hold and its slider's step count wherever its focus is, as before
        for (input in listOf(AccessibilityNodeInfo.ACTION_CLICK, AccessibilityNodeInfo.ACTION_LONG_CLICK, android.R.id.accessibilityActionSetProgress)) {
            assertThat(readerAction(input, isTouchExploring = true).activates).isTrue()
        }
        // A focus move never counts, with or without its focus
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, isTouchExploring = true, isOnReaderFocus = true).activates).isFalse()
    }

    @Test
    fun `a screen reader's focus put on or moved through the page, or an activation, reaches the post, their focus taken off it never does`() {
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)).isEqualTo(ReaderAction(reaches = true, activates = false))
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_CLICK)).isEqualTo(ReaderAction(reaches = true, activates = true))
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)).isEqualTo(ReaderAction(reaches = true, activates = true))
        // A swipe on through the page: WebView moves the reader's focus itself, and TalkBack follows its focus event
        val moves = listOf(
            AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT,
            AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT,
            AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY,
        )
        for (move in moves) assertThat(readerAction(move)).isEqualTo(ReaderAction(reaches = true, activates = false))
        // Leaving the post (TalkBack moving on clears the focus here) gives its page no moment to pull the focus back
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS)).isEqualTo(ReaderAction(reaches = false, activates = false))
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_FOCUS)).isEqualTo(ReaderAction(reaches = false, activates = false))
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)).isEqualTo(ReaderAction(reaches = false, activates = false))
    }

    @Test
    fun `every service's action that stands for a touch is an activation, one input each`() {
        // TalkBack's double-tap and double-tap and hold, Switch Access's select and scrolls, Voice Access's «tap», «long press», «scroll»
        // and dictation into a field: whichever service sends them
        val inputs = listOf(
            AccessibilityNodeInfo.ACTION_CLICK,
            AccessibilityNodeInfo.ACTION_LONG_CLICK,
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            android.R.id.accessibilityActionSetProgress,
        )
        for (input in inputs) assertThat(readerAction(input).activates).isTrue()
        // A focus alone, of a service's or the input's, is none
        val focusOnly = listOf(
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
            AccessibilityNodeInfo.ACTION_FOCUS,
            AccessibilityNodeInfo.ACTION_SELECT,
        )
        for (focus in focusOnly) assertThat(readerAction(focus).activates).isFalse()
    }

    @Test
    fun `an activation is told only for a page the reader may touch`() {
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_CLICK, bound = SpiralPostMountState.NONE).activates).isFalse()
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_CLICK, isShown = false).activates).isFalse()
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_CLICK, isHung = true).activates).isFalse()
        assertThat(readerAction(AccessibilityNodeInfo.ACTION_CLICK, isLive = false).activates).isFalse()
    }

    private fun dispatches(generation: Long = 3, bound: Long = 3, isShown: Boolean = true, isHung: Boolean = false, isLive: Boolean = true) =
        SpiralPostTouchAdmission.dispatches(isLive = isLive, generation = generation, bound = bound, isShown = isShown, isHung = isHung)

    @Test
    fun `a touch is dispatched only into the bound mount, shown and answering, in a live process`() {
        assertThat(dispatches()).isTrue()
        // A mount since replaced, or none bound at all
        assertThat(dispatches(generation = 2)).isFalse()
        assertThat(dispatches(bound = SpiralPostMountState.NONE)).isFalse()
        assertThat(dispatches(generation = SpiralPostMountState.NONE, bound = SpiralPostMountState.NONE)).isFalse()
        // A paused page out of sight, a hung one, a process that never became live
        assertThat(dispatches(isShown = false)).isFalse()
        assertThat(dispatches(isHung = true)).isFalse()
        assertThat(dispatches(isLive = false)).isFalse()
    }

    private fun keyActivates(
        bound: Long = 3,
        isCurrentSlot: Boolean = true,
        isShown: Boolean = true,
        isHung: Boolean = false,
        isLive: Boolean = true,
    ) = SpiralPostTouchAdmission.keyActivates(isLive = isLive, bound = bound, isCurrentSlot = isCurrentSlot, isShown = isShown, isHung = isHung)

    @Test
    fun `a key's activation is told only for the mount bound in the slot still open, shown and answering, in a live process`() {
        assertThat(keyActivates()).isTrue()
        // No mount bound, or a slot closed and replaced at its index since the key went down
        assertThat(keyActivates(bound = SpiralPostMountState.NONE)).isFalse()
        assertThat(keyActivates(isCurrentSlot = false)).isFalse()
        // A paused page out of sight, a hung one, a process that never became live
        assertThat(keyActivates(isShown = false)).isFalse()
        assertThat(keyActivates(isHung = true)).isFalse()
        assertThat(keyActivates(isLive = false)).isFalse()
    }
}
