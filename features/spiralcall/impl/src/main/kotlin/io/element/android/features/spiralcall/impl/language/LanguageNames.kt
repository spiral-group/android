/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import io.element.android.libraries.spiraltools.language.LanguageSearch
import java.text.Collator
import java.util.Locale

/**
 * A language inside a sentence, as the app's language writes it («украинский»). A code Android has no name for takes the catalog's
 * English one, else is itself.
 */
fun languageName(code: String, locale: Locale, catalogName: String? = null): String =
    Locale.forLanguageTag(code).getDisplayName(locale).takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
        ?: catalogName?.takeIf { it.isNotBlank() }
        ?: code

/** A language standing alone, in a menu or a list: «Украинский». */
fun languageTitle(code: String, locale: Locale, catalogName: String? = null): String =
    languageName(code, locale, catalogName).replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }

/** A language of a list. */
data class LanguageRow(val code: String, val title: String)

/** The rows of [offer] in the app's language: those put first, then the rest by name. A [query] finds in all of them, in one list. */
fun languageRows(offer: LanguageOffer, query: String, locale: Locale): Pair<List<LanguageRow>, List<LanguageRow>> {
    val collator = Collator.getInstance(locale)
    val rows = offer.languages
        .map { LanguageRow(it.code, languageTitle(it.code, locale, it.displayName)) }
        .sortedWith(compareBy(collator) { it.title })
    if (query.isNotBlank()) {
        return emptyList<LanguageRow>() to rows.filter { row ->
            LanguageSearch.matches(query, row.code, row.title, nativeName = Locale.forLanguageTag(row.code).let { it.getDisplayName(it) })
        }
    }
    val first = offer.suggested.mapNotNull { code -> rows.find { it.code == code } }
    return first to rows - first.toSet()
}
