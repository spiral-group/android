/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiraltools.language

/**
 * Catalog codes are BCP 47 and sent back byte for byte (`zh-Hans`, `pt-BR`). A phone's locale comes as `Locale.toLanguageTag()`, never as
 * `Locale.toString()`, which writes `zh_TW_#Hant` and the old `iw` and `in`.
 */
object LanguageCodes {
    /** The keyboards that name no language. */
    private val wordlessKeyboards = setOf("emoji", "dictation")

    /**
     * The catalog code closest to a phone's locale: itself, else with its last subtags dropped (`zh-Hans-CN` → `zh-Hans`), else the first of
     * the same spoken language. Null when the catalog has none.
     */
    fun closest(identifier: String, catalog: List<String>): String? {
        val subtags = subtags(identifier)
        return subtags.indices.reversed().firstNotNullOfOrNull { last ->
            val candidate = subtags.take(last + 1).joinToString("-")
            catalog.find { it.equals(candidate, ignoreCase = true) }
        } ?: catalog.find { subtags.isNotEmpty() && isSameSpokenLanguage(it, identifier) }
    }

    /** What the picker suggests: the selected, the phone's languages, then its keyboards', one per spoken language. */
    fun suggested(selected: String?, phone: List<String>, keyboards: List<String>, catalog: List<String>, limit: Int): List<String> {
        val candidates = listOfNotNull(selected) + phone + keyboards.filter { it.lowercase() !in wordlessKeyboards }
        return candidates
            .mapNotNull { candidate -> candidate.takeIf { it in catalog } ?: closest(candidate, catalog) }
            .distinctBy(::base)
            .take(limit)
    }

    private fun isSameSpokenLanguage(one: String, other: String) = base(one) == base(other)

    private fun base(identifier: String) = subtags(identifier).firstOrNull().orEmpty().lowercase()

    private fun subtags(identifier: String) = identifier.split('-', '_').filter { it.isNotEmpty() }
}
