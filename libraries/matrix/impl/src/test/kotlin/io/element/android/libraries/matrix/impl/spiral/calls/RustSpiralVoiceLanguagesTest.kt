/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import org.junit.Test
import org.matrix.rustcomponents.sdk.SpiralCatalogLanguage

/** The catalog's body and the person's languages go to Rust as they are, and its answers come back unchanged; the SDK runs the vectors. */
class RustSpiralVoiceLanguagesTest {
    @Test
    fun `the catalog's body is Rust's to read, its languages come back as Rust read them, and a body it refuses is none`() {
        val bodies = mutableListOf<String>()
        val rules = RustSpiralVoiceLanguages(parse = { body ->
            bodies += body
            if (body == "{}") null else listOf(SpiralCatalogLanguage("zh-Hans", "Chinese (Simplified)"))
        })
        assertThat(rules.parseCatalog("""{"languages":[]}""")).containsExactly(VoiceLanguage("zh-Hans", "Chinese (Simplified)"))
        assertThat(rules.parseCatalog("{}")).isNull()
        assertThat(bodies).containsExactly("""{"languages":[]}""", "{}").inOrder()
    }

    @Test
    fun `the resolve asks Rust with the choice, the app's language, the phone's and the catalog, and returns its answer`() {
        val asked = mutableListOf<List<Any?>>()
        val rules = RustSpiralVoiceLanguages(resolve = { chosen, app, device, catalog ->
            asked += listOf(chosen, app, device, catalog)
            if (app == "uk-UA") "uk" else null
        })
        assertThat(rules.resolved(null, "uk-UA", listOf("en-GB"), listOf("en", "uk"))).isEqualTo("uk")
        assertThat(rules.resolved("de", "xx", emptyList(), listOf("en"))).isNull()
        assertThat(asked).containsExactly(
            listOf(null, "uk-UA", listOf("en-GB"), listOf("en", "uk")),
            listOf("de", "xx", emptyList<String>(), listOf("en")),
        ).inOrder()
    }

    @Test
    fun `the suggested languages and the chip's code are Rust's`() {
        val rules = RustSpiralVoiceLanguages(
            suggest = { selected, preferred, keyboards, catalog, limit -> listOfNotNull(selected) + preferred + keyboards + catalog + "$limit" },
            chip = { if (it == "uk") "UA" else it },
        )
        assertThat(rules.suggested("uk", listOf("en-GB"), listOf("de"), listOf("pl"), limit = 5)).containsExactly("uk", "en-GB", "de", "pl", "5").inOrder()
        assertThat(rules.chipCode("uk")).isEqualTo("UA")
    }
}
