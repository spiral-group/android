/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.edit

import io.element.android.libraries.agents.api.model.TextBounds

/** The platform counts a text's code points after trimming (W5 § 4.2); a typed text is cut at the most it may hold. */
internal object AgentTextLength {
    fun count(text: String): Int = text.trim().let { it.codePointCount(0, it.length) }

    /** [text] with no more than [max] code points, an emoji never cut in two. */
    fun cut(text: String, max: Int): String {
        if (text.codePointCount(0, text.length) <= max) return text
        return text.substring(0, text.offsetByCodePoints(0, max))
    }

    fun isValid(text: String, bounds: TextBounds): Boolean = count(text) in maxOf(bounds.min, 1)..bounds.max
}
