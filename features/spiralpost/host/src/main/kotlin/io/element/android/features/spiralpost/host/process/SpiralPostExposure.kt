/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.graphics.Rect
import android.view.KeyEvent
import androidx.annotation.RequiresApi
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay

/**
 * Whether a slot's page is exposed to a screen reader (TalkBack inside a live post): only while it shows a bound post that drew and
 * answers ([SpiralPostTouchAdmission.exposes]). Each of the slot's states told here exposes its root again at once, so no change of them
 * can leave a page heard that shouldn't be, or the other way; a new bound mount is told with [refresh]. Its own class so the service's
 * wiring is tested without a service (plan :578 (4)).
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
internal class SpiralPostExposure(private val root: SpiralPostTouchRoot, private val bound: () -> Long) {
    // The mount whose page last drew for the main process (its mount's first paint, a reveal): until it has, its cover hides it
    var drawn = SpiralPostMountState.NONE
        set(value) {
            field = value
            refresh()
        }

    var isVisible = true
        set(value) {
            field = value
            refresh()
        }

    var isHung = false
        set(value) {
            field = value
            refresh()
        }

    fun refresh() {
        root.isExposed = SpiralPostTouchAdmission.exposes(bound(), drawn, isVisible, isHung)
    }
}

/**
 * A screen reader's [action] on the page in this root, as [counts] says it counts (TalkBack inside a live post): the reader reached it, so
 * the page may move their focus a moment; an action that stands for a touch is told to the main process ([activated], whether on a field),
 * which gives the post's window the input, and only then is the page's [field] asked for as after a tap.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
internal fun SpiralPostTouchRoot.readerActed(action: Int, field: Rect?, counts: ReaderAction, activated: (isField: Boolean) -> Unit) {
    if (counts.reaches) readerReached(action)
    if (!counts.activates) return
    activated(field != null)
    if (field != null) readerField(field)
}

/** The keys that activate what has the focus: Enter (the keypad's too), Space, the D-pad's centre. */
internal val SpiralActivationKeys = setOf(
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER,
    KeyEvent.KEYCODE_SPACE,
    KeyEvent.KEYCODE_DPAD_CENTER,
)

/**
 * Whether [event] activates what has the focus, once: the press of an activation key ([SpiralActivationKeys]), not its repeats while held
 * nor its release. A key that only moves the focus (Tab, the arrows) is none.
 */
internal fun isActivationKey(event: KeyEvent): Boolean =
    event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode in SpiralActivationKeys
