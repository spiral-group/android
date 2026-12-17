/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The viewer's one way out (W10 § 6.1): ✕, a drag down, Back, Reply and the message being removed all close it through here,
 * and only the first of them does. [onClose] gets what the first one asked to do on the way out (Reply's request), to run
 * before the viewer leaves.
 */
class CloseOnce(private val onClose: (beforeLeaving: () -> Unit) -> Unit) {
    /** True once a close has started; Back is still taken then, so that it can't reach the screen below. */
    var isClosing: Boolean by mutableStateOf(false)
        private set

    /** Returns whether this call closed the viewer; [beforeLeaving] runs only for the call that did. */
    fun close(beforeLeaving: () -> Unit = {}): Boolean {
        if (isClosing) return false
        isClosing = true
        onClose(beforeLeaving)
        return true
    }
}
