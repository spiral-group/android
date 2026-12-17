/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouchBudget
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire

/**
 * Which touches the main process forwards `:posts` takes (AD68 (1)), in two steps: on Binder's thread, a touch for a real slot and mount,
 * well formed, within the slot's budget ([arrives]); on the main thread, only into the mount bound in the slot now, shown and answering, in
 * a `:posts` that is live ([dispatches]). Its own class so the service's rule is tested without a service.
 */
internal class SpiralPostTouchAdmission(nowMillis: () -> Long) {
    // Per slot, asked on Binder's threads: a touch stream past a person's is dropped before it reaches the main thread
    private val budgets = Array(SpiralPostWire.MAX_SLOTS) { SpiralPostTouchBudget(nowMillis) }

    // A screen reader's exploring finger has a budget of its own: a flood of hovers starves no touch, nor the other way
    private val hoverBudgets = Array(SpiralPostWire.MAX_SLOTS) { SpiralPostTouchBudget(nowMillis) }

    /** On Binder's thread: whether [touch] for [slot]'s mount [generation] goes on to the main thread. */
    fun arrives(slot: Int, generation: Long, touch: SpiralPostTouch?): Boolean {
        if (!SpiralPostWire.isSlot(slot) || generation <= SpiralPostMountState.NONE) return false
        if (touch == null || !SpiralPostWire.isTouch(touch)) return false
        return budgets[slot].take(touch.actionMasked)
    }

    /**
     * On Binder's thread: whether [hover] for [slot]'s mount [generation] goes on to the main thread: as a touch, a real slot and mount,
     * well formed ([SpiralPostWire.isHover]), within its own budget, where a hover's move counts as a finger's move.
     */
    fun hoverArrives(slot: Int, generation: Long, hover: SpiralPostHover?): Boolean {
        if (!SpiralPostWire.isSlot(slot) || generation <= SpiralPostMountState.NONE) return false
        if (hover == null || !SpiralPostWire.isHover(hover)) return false
        return hoverBudgets[slot].take(if (hover.action == MotionEvent.ACTION_HOVER_MOVE) MotionEvent.ACTION_MOVE else hover.action)
    }

    companion object {
        /**
         * Whether a screen reader sees a slot's page: a post bound in it that has drawn for the main process ([drawn], its mount's paint or
         * a reveal's), shown, answering. Before it drew, its cover still hides it in its row.
         */
        fun exposes(bound: Long, drawn: Long, isShown: Boolean, isHung: Boolean): Boolean =
            bound != SpiralPostMountState.NONE && drawn == bound && isShown && !isHung

        /**
         * What a screen reader's [action] on a slot's page counts for: whether the reader reached the post ([isReaderReach]), so its page may
         * move their focus a moment; and whether it is told to the main process as the reader's activation, which only a page it may touch
         * ([dispatches]) tells. Under TalkBack ([isTouchExploring]) a scroll counts only on the node its focus is on ([isOnReaderFocus]: a
         * slider's step): TalkBack scrolls the page on by itself as it reads, and its focus moves never count (plan «a screen reader's own
         * scroll counts as a touch»). Switch Access and Voice Access move no reader's focus, and every scroll of theirs is the person's.
         */
        fun readerAction(
            action: Int,
            isTouchExploring: Boolean,
            isOnReaderFocus: Boolean,
            isLive: Boolean,
            bound: Long,
            isShown: Boolean,
            isHung: Boolean,
        ) = ReaderAction(
            reaches = isReaderReach(action),
            activates = isActivation(action, isTouchExploring, isOnReaderFocus) && dispatches(isLive, bound, bound, isShown, isHung),
        )

        /**
         * [readerAction] as the service asks it: whether TalkBack or another service exploring by touch runs, read from [accessibility] at
         * the action, the phone's own answer.
         */
        fun readerAction(
            action: Int,
            accessibility: AccessibilityManager?,
            isOnReaderFocus: Boolean,
            isLive: Boolean,
            bound: Long,
            isShown: Boolean,
            isHung: Boolean,
        ) = readerAction(
            action = action,
            isTouchExploring = accessibility?.isTouchExplorationEnabled == true,
            isOnReaderFocus = isOnReaderFocus,
            isLive = isLive,
            bound = bound,
            isShown = isShown,
            isHung = isHung,
        )

        private fun isActivation(action: Int, isTouchExploring: Boolean, isOnReaderFocus: Boolean): Boolean = when {
            action !in SpiralReaderActivations -> false
            action in SpiralReaderScrolls && isTouchExploring -> isOnReaderFocus
            else -> true
        }

        /**
         * Whether a hardware key's activation on a slot's page is told to the main process as the reader's activation: only for the mount
         * [bound] in the slot, the slot still the one open at its index ([isCurrentSlot]), and a page it may touch ([dispatches]).
         */
        fun keyActivates(isLive: Boolean, bound: Long, isCurrentSlot: Boolean, isShown: Boolean, isHung: Boolean): Boolean =
            isCurrentSlot && dispatches(isLive, bound, bound, isShown, isHung)

        /** On the main thread: whether a touch for [generation] goes into a slot whose bound mount is [bound], [isShown] and answering. */
        fun dispatches(isLive: Boolean, generation: Long, bound: Long, isShown: Boolean, isHung: Boolean): Boolean {
            val isBound = generation != SpiralPostMountState.NONE && bound == generation
            return isLive && isBound && isShown && !isHung
        }
    }
}

/** What a screen reader's action on a slot's page counts for ([SpiralPostTouchAdmission.readerAction]). */
internal data class ReaderAction(val reaches: Boolean, val activates: Boolean)
