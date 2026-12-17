/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogSection
import kotlinx.collections.immutable.ImmutableList

/**
 * The catalogue screen (I7 § 1.2, § 1.3).
 *
 * @property showsIntroduction the first visit's introduction covers the catalogue, until «See the catalogue».
 * @property introduction the introduction's stills, P4's three.
 * @property content what shows under the chips.
 * @property query what the search field holds.
 * @property chips the shelves a chip picks, after «All», in the order the shelves show.
 * @property selectedChip the chosen shelf's id; none is «All».
 * @property hasAgent the person has an agent of their own, which can make a post the catalogue hasn't, and «Yours» lists its threads.
 * @property agentPicker the person's agents to choose from, once «The agent will make» was chosen and they have several.
 * @property eventSink the person's actions.
 */
data class SpiralCatalogState(
    val showsIntroduction: Boolean,
    val introduction: ImmutableList<SpiralCatalogItem>,
    val content: CatalogContent,
    val query: String,
    val chips: ImmutableList<CatalogChip>,
    val selectedChip: String?,
    val hasAgent: Boolean,
    val agentPicker: ImmutableList<AgentCard>?,
    val eventSink: (SpiralCatalogEvent) -> Unit,
)

data class CatalogChip(val sectionId: String, val title: String)

sealed interface CatalogContent {
    /** The skeleton, the size of the shelves. */
    data object Loading : CatalogContent

    /** No answer, a status that isn't 2xx, or an index P4 can't read: Retry. */
    data object Failed : CatalogContent

    /** The index is newer than this build reads: `spiral_app_needs_update` and Update. */
    data object NeedsUpdate : CatalogContent

    /** «All» and no search: the «New» slider on top, then one shelf per section. */
    data class Shelves(val newItems: ImmutableList<SpiralCatalogItem>, val sections: ImmutableList<SpiralCatalogSection>) : CatalogContent

    /** A chip or a search: a two-column grid. */
    data class Grid(val items: ImmutableList<SpiralCatalogItem>) : CatalogContent

    /**
     * A search found nothing: «The agent will make "[query]"» when [offersAgent], else the hint; while the person's agents aren't known
     * ([agentUnknown]) neither, as iOS's `agentUnknown` (decision 129): a read on its way says nothing yet, a failed one says so and reads
     * them again.
     */
    data class NoResults(val query: String, val offersAgent: Boolean, val agentUnknown: AgentUnknown? = null) : CatalogContent
}

/** Why whether the person has an agent isn't known. */
enum class AgentUnknown {
    Loading,
    Failed,
}

sealed interface SpiralCatalogEvent {
    data object Retry : SpiralCatalogEvent

    /** «See the catalogue» on the introduction. */
    data object SeeCatalogue : SpiralCatalogEvent

    data class Search(val query: String) : SpiralCatalogEvent

    /** A chip; none is «All». */
    data class SelectChip(val sectionId: String?) : SpiralCatalogEvent

    /** Read the person's agents again, after a failed read. */
    data object RetryAgents : SpiralCatalogEvent

    /** «The agent will make "[query]"»: the search goes to the agent's thread as «Describe a new one» (I7 § 1.3, I7b). */
    data class DescribeNew(val query: String) : SpiralCatalogEvent

    /** The agent chosen on the picker: the thread starts with them. */
    data class PickAgent(val agent: UserId) : SpiralCatalogEvent

    /** The picker closed with no agent chosen. */
    data object DismissPicker : SpiralCatalogEvent
}
