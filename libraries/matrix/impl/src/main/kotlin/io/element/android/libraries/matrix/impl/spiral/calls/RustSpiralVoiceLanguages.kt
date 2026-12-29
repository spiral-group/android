/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.spiral.calls.SpiralVoiceLanguages
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import org.matrix.rustcomponents.sdk.SpiralCatalogLanguage
import org.matrix.rustcomponents.sdk.spiralLanguageChipCode
import org.matrix.rustcomponents.sdk.spiralLanguageResolved
import org.matrix.rustcomponents.sdk.spiralLanguageSuggested
import org.matrix.rustcomponents.sdk.spiralVoiceLanguagesParse

/** Rust's catalog and language rules (`spiral_voice_languages_parse`, `spiral_language_*`), and nothing else. */
@ContributesBinding(AppScope::class)
class RustSpiralVoiceLanguages(
    private val parse: (String) -> List<SpiralCatalogLanguage>? = ::spiralVoiceLanguagesParse,
    private val resolve: (String?, String, List<String>, List<String>) -> String? = ::spiralLanguageResolved,
    private val suggest: (String?, List<String>, List<String>, List<String>, UInt) -> List<String> = ::spiralLanguageSuggested,
    private val chip: (String) -> String = ::spiralLanguageChipCode,
) : SpiralVoiceLanguages {
    override fun parseCatalog(body: String): List<VoiceLanguage>? = parse(body)?.map { VoiceLanguage(it.code, it.displayName) }

    override fun resolved(chosen: String?, appLanguage: String, deviceLanguages: List<String>, catalog: List<String>): String? =
        resolve(chosen, appLanguage, deviceLanguages, catalog)

    override fun suggested(selected: String?, preferred: List<String>, keyboards: List<String>, catalog: List<String>, limit: Int): List<String> =
        suggest(selected, preferred, keyboards, catalog, limit.toUInt())

    override fun chipCode(language: String): String = chip(language)
}
