/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.content.Intent
import io.element.android.libraries.spirallinks.SpiralLinks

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

/**
 * What the activity keeps of its intent once it was routed: all of it, but of the way back of the page that confirms a phone number, whose
 * address has a live code in it, only that the app was opened.
 */
fun routedIntent(intent: Intent, links: SpiralLinks): Intent =
    if (intent.dataString?.let(links::phoneLinkReturn) == null) intent else Intent(Intent.ACTION_MAIN).setComponent(intent.component)
