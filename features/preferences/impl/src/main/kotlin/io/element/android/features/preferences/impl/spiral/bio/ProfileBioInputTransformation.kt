/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import io.element.android.libraries.spiralrules.profile.FeedBio

/** The field stops at the limit by `FeedBio.limited`; only what doesn't fit is taken out, so the caret stays where the person writes. */
internal object ProfileBioInputTransformation : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val old = originalText.toString()
        val new = asCharSequence().toString()
        // A keyboard may put in the same words again; a stored longer bio stays as it is then
        if (new == old) return
        val limited = FeedBio.limited(new, old = old)
        when (limited) {
            new -> Unit
            old -> revertAllChanges()
            else -> {
                val head = new.commonPrefixWith(limited).length
                val tail = new.drop(head).commonSuffixWith(limited.drop(head)).length
                replace(head, new.length - tail, limited.substring(head, limited.length - tail))
            }
        }
    }
}
