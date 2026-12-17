/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogSection
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Every state of the catalogue, with sample templates (previews have no stills: every card is the grey placeholder). */
open class SpiralCatalogStatePreviewParam : PreviewParameterProvider<SpiralCatalogState> {
    override val values: Sequence<SpiralCatalogState>
        get() = sequenceOf(
            aCatalogState(content = CatalogContent.Shelves(newItems = persistentListOf(aCatalogItem("tic", "Tic-tac-toe", isNew = true)), sections = sections)),
            aCatalogState(content = CatalogContent.Shelves(newItems = newItems, sections = sections), hasAgent = false),
            aCatalogState(content = CatalogContent.Loading),
            aCatalogState(content = CatalogContent.Failed),
            aCatalogState(content = CatalogContent.NeedsUpdate),
            aCatalogState(content = CatalogContent.Grid(sections.first().items.toImmutableList()), selectedChip = "two"),
            aCatalogState(content = CatalogContent.Grid(persistentListOf(aCatalogItem("poll", "Poll"))), query = "pol"),
            aCatalogState(content = CatalogContent.NoResults(query = "a crossword about cats", offersAgent = true), query = "a crossword about cats"),
            aCatalogState(content = CatalogContent.NoResults(query = "a crossword", offersAgent = false), query = "a crossword", hasAgent = false),
            aCatalogState(content = CatalogContent.Loading, showsIntroduction = true),
        )
}

private val newItems = persistentListOf(
    aCatalogItem("tic", "Tic-tac-toe", isNew = true),
    aCatalogItem("sealed", "Rock, paper, scissors with a very long name that wraps onto lines", isNew = true),
)

private val sections = persistentListOf(
    SpiralCatalogSection(
        id = "two",
        title = "For two",
        items = listOf(
            aCatalogItem("tic", "Tic-tac-toe", isNew = true),
            aCatalogItem("sealed", "Rock, paper, scissors"),
            aCatalogItem("chess", "Chess with a long name that takes more than two lines here"),
        ),
    ),
    SpiralCatalogSection(
        id = "decide",
        title = "Decide together",
        items = listOf(aCatalogItem("poll", "Poll"), aCatalogItem("wheel", "Wheel of fortune")),
    ),
)

internal fun aCatalogItem(id: String, title: String, isNew: Boolean = false) = SpiralCatalogItem(
    id = id,
    title = title,
    description = "One line about what $title does in a chat",
    ask = null,
    aspect = "square",
    runtime = "1",
    source = "tpl-$id",
    module = "templates/$id/module.js",
    moduleSha256 = null,
    manifest = "{}",
    still = null,
    facts = emptyList(),
    isNew = isNew,
)

internal fun aCatalogState(
    content: CatalogContent,
    showsIntroduction: Boolean = false,
    query: String = "",
    selectedChip: String? = null,
    hasAgent: Boolean = true,
) = SpiralCatalogState(
    showsIntroduction = showsIntroduction,
    introduction = sections.first().items.toImmutableList(),
    content = content,
    query = query,
    chips = sections.map { CatalogChip(it.id, it.title) }.toImmutableList(),
    selectedChip = selectedChip,
    hasAgent = hasAgent,
    agentPicker = null,
    eventSink = {},
)
