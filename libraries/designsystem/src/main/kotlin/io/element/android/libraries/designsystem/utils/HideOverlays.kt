/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils

import android.os.Build
import android.view.MotionEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.IntSize
import io.element.android.libraries.androidutils.system.OverlayHolds
import io.element.android.libraries.androidutils.system.OverlayWindow

/**
 * Hides other apps' overlays over the window while the screen is shown (security baseline F13), on a screen where one tap decides: an
 * approval, a consent, an invitation. Android 12 and later; below that, its confirming buttons take [dropObscuredTouches]. Never on the
 * timeline, the composer or a list: accessibility overlays and system windows stay, but screen dimmers and the like go while it is shown.
 */
@Composable
fun HideOverlays() = HideOverlays(OverlayWindow)

@Composable
internal fun HideOverlays(holds: OverlayHolds) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, holds) {
        val holder = Any()
        holds.hold(window, holder)
        onDispose { holds.release(window, holder) }
    }
}

/**
 * Drops a touch that came through another app's window drawn over this one (security baseline F13), as `filterTouchesWhenObscured` does
 * for a view: for the button that confirms on a screen that calls [HideOverlays], or a dialog's buttons through its content. Only below
 * Android 12, where overlays can't be hidden; from 12 [HideOverlays] removes them and what is left above (accessibility overlays) must
 * still let the person tap. A dropped gesture says why through [notice], in the screen's own [ObscuredTouchMessage]: from Android 10 any
 * overlay anywhere over the window (a night filter, a chat head) marks every touch, and a button that silently does nothing would leave
 * the person stuck. Never in a toast: on Android 11 SystemUI draws it, another window over the button, so each retap was dropped again
 * (reproduced on API 30, 2026-12-09). A later touch that goes through clears it.
 */
fun Modifier.dropObscuredTouches(notice: ObscuredTouchNotice): Modifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) this else this then DropObscuredTouches(notice)

private data class DropObscuredTouches(val notice: ObscuredTouchNotice) : ModifierNodeElement<DropObscuredTouchesNode>() {
    override fun create() = DropObscuredTouchesNode(notice)

    override fun update(node: DropObscuredTouchesNode) {
        node.notice = notice
    }
}

private class DropObscuredTouchesNode(var notice: ObscuredTouchNotice) : Modifier.Node(), PointerInputModifierNode {
    /** Whether this gesture was already told why it does nothing. */
    private var isTold = false

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        // Before the button sees it: every event of the gesture, as a view checks each one
        if (pass != PointerEventPass.Initial) return
        val isDown = pointerEvent.changes.all { it.changedToDownIgnoreConsumed() }
        if (isDown) isTold = false
        if (pointerEvent.motionEvent?.isObscured() != true) {
            // A touch that goes through: the reason has done its work
            if (isDown) notice.clear()
            return
        }
        pointerEvent.changes.forEach { it.consume() }
        if (!isTold) {
            isTold = true
            notice.show()
        }
    }

    override fun onCancelPointerInput() = Unit
}

/** Whether another window covered this one, wholly or (from Android 10) in part, where the event happened. */
internal fun MotionEvent.isObscured(): Boolean {
    val partly = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED else 0
    return flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or partly) != 0
}
