/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.posts

/**
 * The catalogue of ready posts as the SDK's posts crate reads it (P4, `spiral_catalog.rs`; I7 § 3): reading `index.json`, its shelves,
 * search, links, the introduction, the «New» list, the titles a template's post shows and the digest check. One implementation for both
 * apps; the app fetches, keeps and draws, and decides none of it. Pure and synchronous.
 */
interface SpiralCatalogs {
    /**
     * `index.json` read for a reader of [languages], the app's languages in order (`uk-UA` reads as `uk` in Rust): a catalogue, or why
     * there is none.
     */
    fun parse(indexJson: String, languages: List<String>): SpiralCatalogParse

    /** The most `index.json`, or the titles kept from it, may weigh, in bytes. */
    fun maxBytes(): Long

    /** The most a template's module, a post's artifact, may weigh, in bytes (`spiral_post_artifact_max_bytes`); its still is held to it too. */
    fun maxFileBytes(): Long

    /** The card title of a post whose app id is [appId], from the kept [storedTitlesJson], in [languages]; none: the post's own stands. */
    fun templateTitle(storedTitlesJson: String, appId: String, languages: List<String>): String?

    /** Whether a fetched module or still is the one the index describes. One that isn't is missing. */
    fun digestMatches(bytes: ByteArray, expected: String): Boolean
}

sealed interface SpiralCatalogParse {
    data class Read(val catalog: SpiralCatalog) : SpiralCatalogParse

    /** The format is newer than this build reads: ask for an update. */
    data object NewerFormat : SpiralCatalogParse

    /** Not a catalogue this build reads: a failed load. */
    data object Unreadable : SpiralCatalogParse
}

/** A catalogue read in the reader's languages. It never changes: a new `index.json` is a new one. */
interface SpiralCatalog {
    /** Every template this build runs, in the catalogue's order. */
    fun items(): List<SpiralCatalogItem>

    /** The shelves as a room of [people] (joined people, agents aside) sees them; none or 0 is an unknown count. */
    fun sections(people: Int?): List<SpiralCatalogSection>

    /** What a catalogue link's template id is to this build. */
    fun resolve(id: String): SpiralCatalogResolution

    /** What a search finds, on the shelf [sectionId] when it names one; none when [query] is no search (blank). */
    fun search(query: String, people: Int?, sectionId: String?): List<SpiralCatalogItem>?

    /** The introduction's three (fewer when the shelves hold fewer). */
    fun introduction(): List<SpiralCatalogItem>

    /** The «New» slider's templates, in the catalogue's order. */
    fun newItems(): List<SpiralCatalogItem>

    /** The titles to keep, for [SpiralCatalogs.templateTitle]. */
    fun titlesJson(): String
}

/** A template this build runs, in the reader's language (`SpiralCatalogItem`). */
data class SpiralCatalogItem(
    val id: String,
    val title: String,
    val description: String,
    val ask: String?,
    val aspect: String,
    val runtime: String,
    val source: String,
    val module: String,
    val moduleSha256: String?,
    val manifest: String,
    val still: SpiralCatalogStill?,
    val facts: List<SpiralCatalogFact>,
    val isNew: Boolean,
)

/** A card's still: its path under the catalogue's base, the digest it must have, and its language. */
data class SpiralCatalogStill(val path: String, val sha256: String?, val language: String)

/** A shelf: its title in the reader's language and what this build runs of it, never nothing. */
data class SpiralCatalogSection(val id: String, val title: String, val items: List<SpiralCatalogItem>)

sealed interface SpiralCatalogResolution {
    data class Template(val item: SpiralCatalogItem) : SpiralCatalogResolution

    data object NeedsNewerApp : SpiralCatalogResolution

    data object Unknown : SpiralCatalogResolution
}

/** One fact on a post's page, from the shell's closed set (`catalog-facts.mjs`). The words and icons are the app's. */
enum class SpiralCatalogFact {
    PlayersSolo,
    PlayersTwo,
    PlayersGroup,
    Sealed,
    SealedTwo,
    Secret,
    Turns,
    Live,
    SameForAll,
    Score,
    Names,
    AgentFills,
    Shown,
    Together,
}
