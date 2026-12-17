/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalog
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogFact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogParse
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogResolution
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogSection
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogStill
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogs
import org.matrix.rustcomponents.sdk.SpiralCatalogRefusal
import org.matrix.rustcomponents.sdk.spiralCatalogDigestMatches
import org.matrix.rustcomponents.sdk.spiralCatalogMaxBytes
import org.matrix.rustcomponents.sdk.spiralCatalogParse
import org.matrix.rustcomponents.sdk.spiralCatalogTemplateTitle
import org.matrix.rustcomponents.sdk.spiralPostArtifactMaxBytes
import org.matrix.rustcomponents.sdk.SpiralCatalog as RustSpiralCatalog
import org.matrix.rustcomponents.sdk.SpiralCatalogFact as RustSpiralCatalogFact
import org.matrix.rustcomponents.sdk.SpiralCatalogItem as RustSpiralCatalogItem
import org.matrix.rustcomponents.sdk.SpiralCatalogResolution as RustSpiralCatalogResolution
import org.matrix.rustcomponents.sdk.SpiralCatalogSection as RustSpiralCatalogSection
import org.matrix.rustcomponents.sdk.SpiralCatalogStill as RustSpiralCatalogStill

/**
 * The app's mapping of the SDK's catalogue (P4, `spiral_catalog_*`): types only. Every order, filter, search, language and digest is the
 * crate's; nothing here re-decides one.
 */
@ContributesBinding(AppScope::class)
class RustSpiralCatalogs : SpiralCatalogs {
    override fun parse(indexJson: String, languages: List<String>): SpiralCatalogParse = try {
        SpiralCatalogParse.Read(RustCatalog(spiralCatalogParse(indexJson, languages)))
    } catch (refusal: SpiralCatalogRefusal) {
        when (refusal) {
            is SpiralCatalogRefusal.NewerFormat -> SpiralCatalogParse.NewerFormat
            is SpiralCatalogRefusal.Unreadable -> SpiralCatalogParse.Unreadable
        }
    }

    override fun maxBytes(): Long = spiralCatalogMaxBytes().toLong()

    override fun maxFileBytes(): Long = spiralPostArtifactMaxBytes().toLong()

    override fun templateTitle(storedTitlesJson: String, appId: String, languages: List<String>): String? =
        spiralCatalogTemplateTitle(storedTitlesJson, appId, languages)

    override fun digestMatches(bytes: ByteArray, expected: String): Boolean = spiralCatalogDigestMatches(bytes, expected)
}

/** One read catalogue. It holds the SDK's object for as long as the screen that read it; the SDK frees it when it is collected. */
private class RustCatalog(private val inner: RustSpiralCatalog) : SpiralCatalog {
    override fun items(): List<SpiralCatalogItem> = inner.items().map { it.map() }

    // An unknown count is none or 0, as the SDK reads it
    override fun sections(people: Int?): List<SpiralCatalogSection> = inner.sections(people?.coerceAtLeast(0)?.toUInt()).map { it.map() }

    override fun resolve(id: String): SpiralCatalogResolution = when (val resolution = inner.resolve(id)) {
        is RustSpiralCatalogResolution.Template -> SpiralCatalogResolution.Template(resolution.item.map())
        RustSpiralCatalogResolution.NeedsNewerApp -> SpiralCatalogResolution.NeedsNewerApp
        RustSpiralCatalogResolution.Unknown -> SpiralCatalogResolution.Unknown
    }

    override fun search(query: String, people: Int?, sectionId: String?): List<SpiralCatalogItem>? =
        inner.search(query, people?.coerceAtLeast(0)?.toUInt(), sectionId)?.map { it.map() }

    override fun introduction(): List<SpiralCatalogItem> = inner.introduction().map { it.map() }

    override fun newItems(): List<SpiralCatalogItem> = inner.newItems().map { it.map() }

    override fun titlesJson(): String = inner.titlesJson()
}

private fun RustSpiralCatalogSection.map() = SpiralCatalogSection(id = id, title = title, items = items.map { it.map() })

private fun RustSpiralCatalogItem.map() = SpiralCatalogItem(
    id = id,
    title = title,
    description = description,
    ask = ask,
    aspect = aspect,
    runtime = runtime,
    source = source,
    module = module,
    moduleSha256 = moduleSha256,
    manifest = manifest,
    still = still?.map(),
    facts = facts.map { it.map() },
    isNew = isNew,
)

private fun RustSpiralCatalogStill.map() = SpiralCatalogStill(path = path, sha256 = sha256, language = language)

private fun RustSpiralCatalogFact.map() = when (this) {
    RustSpiralCatalogFact.PLAYERS_SOLO -> SpiralCatalogFact.PlayersSolo
    RustSpiralCatalogFact.PLAYERS_TWO -> SpiralCatalogFact.PlayersTwo
    RustSpiralCatalogFact.PLAYERS_GROUP -> SpiralCatalogFact.PlayersGroup
    RustSpiralCatalogFact.SEALED -> SpiralCatalogFact.Sealed
    RustSpiralCatalogFact.SEALED_TWO -> SpiralCatalogFact.SealedTwo
    RustSpiralCatalogFact.SECRET -> SpiralCatalogFact.Secret
    RustSpiralCatalogFact.TURNS -> SpiralCatalogFact.Turns
    RustSpiralCatalogFact.LIVE -> SpiralCatalogFact.Live
    RustSpiralCatalogFact.SAME_FOR_ALL -> SpiralCatalogFact.SameForAll
    RustSpiralCatalogFact.SCORE -> SpiralCatalogFact.Score
    RustSpiralCatalogFact.NAMES -> SpiralCatalogFact.Names
    RustSpiralCatalogFact.AGENT_FILLS -> SpiralCatalogFact.AgentFills
    RustSpiralCatalogFact.SHOWN -> SpiralCatalogFact.Shown
    RustSpiralCatalogFact.TOGETHER -> SpiralCatalogFact.Together
}
