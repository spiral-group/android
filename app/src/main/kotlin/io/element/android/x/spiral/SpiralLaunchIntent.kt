/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

/**
 * Whether the activity's intent is still to be routed. Android gives a recreated activity the intent it was launched with, which was routed
 * then; routing it again would take the person back to that link or notification, over what they opened since.
 *
 * @param isRecreated whether the activity has a saved state.
 */
class SpiralLaunchIntent(isRecreated: Boolean) {
    private var isPending = !isRecreated

    /** An intent came before the first screen was there, as after the process was killed, and is the activity's now. */
    fun onNewIntent() {
        isPending = true
    }

    /** True once for each intent. */
    fun consume(): Boolean = isPending.also { isPending = false }
}
