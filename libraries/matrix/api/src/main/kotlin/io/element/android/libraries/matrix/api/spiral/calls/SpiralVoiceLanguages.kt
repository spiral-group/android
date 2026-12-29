/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.calls

/** One language of the voice catalog: [code] in the catalog's exact form (`uk`, `zh-Hans`, `pt-BR`), [displayName] its English name. */
data class VoiceLanguage(
    val code: String,
    val displayName: String,
)

/**
 * The voice catalog and one's language, as Rust decides them for both apps (`spiral-platform` `call::language`, W8 § 3, SDK spiral.7).
 * The app keeps the catalog and reads the languages; it adds no rule on top of these answers.
 */
interface SpiralVoiceLanguages {
    /**
     * The catalog's body (`GET /api/v1/voice/languages`), or null when it isn't one. An empty list is an empty catalog: the app
     * keeps the one it has.
     */
    fun parseCatalog(body: String): List<VoiceLanguage>?

    /**
     * The only code ever published or asked for (ADR-0094 D1): [chosen] while [catalog] has it exactly, else the closest of
     * [appLanguage], then of [deviceLanguages], each a BCP 47 tag. Null without a catalog or a match: then nothing is published.
     */
    fun resolved(chosen: String?, appLanguage: String, deviceLanguages: List<String>, catalog: List<String>): String?

    /**
     * The languages a list puts first, at most [limit]: the [selected] one, the phone's most [preferred] ones, then the [keyboards]', as
     * [catalog] has them and one per spoken language.
     */
    fun suggested(selected: String?, preferred: List<String>, keyboards: List<String>, catalog: List<String>, limit: Int): List<String>

    /** [language] as a chip shows it: `uk` is «UA». */
    fun chipCode(language: String): String
}
