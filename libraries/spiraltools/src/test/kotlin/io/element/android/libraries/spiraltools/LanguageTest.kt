/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiraltools

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiraltools.language.LanguageCodes
import io.element.android.libraries.spiraltools.language.LanguageSearch
import org.junit.Rule
import org.junit.Test

class LanguageTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the catalog code closest to a locale`() {
        for (case in vectors("closestLanguage", count = 9)) {
            expect.withMessage("$case").that(LanguageCodes.closest(case.requireText("id"), case.texts("catalog"))).isEqualTo(case.text("code"))
        }
    }

    @Test
    fun `the languages suggested`() {
        for (case in vectors("suggestedLanguages", count = 3)) {
            val codes = LanguageCodes.suggested(
                selected = case.text("selected"),
                phone = case.texts("phone"),
                keyboards = case.texts("keyboards"),
                catalog = case.texts("catalog"),
                limit = case.number("limit"),
            )
            expect.withMessage("$case").that(codes).isEqualTo(case.texts("codes"))
        }
    }

    @Test
    fun `the language search`() {
        for (case in vectors("languageSearch", count = 8)) {
            val matches = LanguageSearch.matches(case.requireText("query"), case.requireText("code"), case.requireText("shown"), case.text("native"))
            expect.withMessage("$case").that(matches).isEqualTo(case.flag("ok"))
        }
    }

    @Test
    fun `an empty locale is no language`() {
        assertThat(LanguageCodes.closest("", listOf("en"))).isNull()
        assertThat(LanguageCodes.closest("-_", listOf("en"))).isNull()
        assertThat(LanguageCodes.suggested(selected = null, phone = listOf(""), keyboards = emptyList(), catalog = listOf("en"), limit = 5)).isEmpty()
    }

    @Test
    fun `the search works in the scripts of the app`() {
        fun matches(query: String, shown: String) = LanguageSearch.matches(query, code = "xx", shownName = shown, nativeName = null)
        assertThat(matches("нім", "Німецька")).isTrue()
        assertThat(matches("РОСІЙ", "російська")).isTrue()
        assertThat(matches("हिन्दी", "हिन्दी")).isTrue()
        assertThat(matches("нім", "Румунська")).isFalse()
    }
}
