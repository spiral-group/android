/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.util.Locale

class LanguageNamesTest {
    @Test
    fun `a language is named in the app's language, in a sentence as that language writes it, alone with a capital`() {
        val ukrainian = Locale.forLanguageTag("uk")
        assertThat(languageName("en", ukrainian)).isEqualTo("англійська")
        assertThat(languageTitle("en", ukrainian)).isEqualTo("Англійська")
        assertThat(languageTitle("uk", Locale.ENGLISH)).isEqualTo("Ukrainian")
    }

    @Test
    fun `a code without a name here takes the catalog's, else is itself`() {
        assertThat(languageTitle("qqx", Locale.ENGLISH, "Newspeak")).isEqualTo("Newspeak")
        assertThat(languageName("qqx", Locale.ENGLISH)).isEqualTo("qqx")
    }

    @Test
    fun `the suggested languages come first in their order, then the rest by name, none twice`() {
        val (suggested, others) = languageRows(aLanguageOffer().copy(suggested = listOf("uk", "en")), query = "", Locale.ENGLISH)
        assertThat(suggested.map { it.code }).containsExactly("uk", "en").inOrder()
        assertThat(others.map { it.title }).containsExactly("French", "German", "Newspeak", "Polish").inOrder()
    }

    @Test
    fun `a search is one list, found by the name here, the language's own name and its code`() {
        fun found(query: String) = languageRows(aLanguageOffer(), query, Locale.ENGLISH).let { (suggested, others) ->
            assertThat(suggested).isEmpty()
            others.map { it.code }
        }
        assertThat(found("germ")).containsExactly("de")
        assertThat(found("deutsch")).containsExactly("de")
        assertThat(found("francais")).containsExactly("fr")
        assertThat(found("uk")).containsExactly("uk")
        assertThat(found("klingon")).isEmpty()
    }
}
