/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiraltools.language

import java.text.Normalizer

/** The one search of every language list (question 403, L10). */
object LanguageSearch {
    private val marks = Regex("\\p{Mn}+")

    /**
     * Whether a language answers [query]: somewhere in the name its row shows or in its name for itself, or at the start of its code. Case,
     * diacritics and width don't count. A blank query matches all.
     */
    fun matches(query: String, code: String, shownName: String, nativeName: String?): Boolean {
        val wanted = query.trim()
        return wanted.isEmpty() ||
            listOfNotNull(shownName, nativeName).any { folded(wanted) in folded(it) } ||
            folded(code.replace('_', '-')).startsWith(folded(wanted.replace('_', '-')))
    }

    private fun folded(text: String) = marks.replace(Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD), "")
}
