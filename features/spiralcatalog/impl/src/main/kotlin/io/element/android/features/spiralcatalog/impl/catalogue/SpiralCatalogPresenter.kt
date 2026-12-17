/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogIntroduction
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.post.CatalogAssistant
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogHandOffs
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalog
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The catalogue for a room of [people] (joined people, agents aside; none when unknown): its shelves, chips and search as P4 answers them,
 * the introduction once per install, and whether the person's agent can make what a search didn't find (I7 § 1.2, § 1.3). The shelves
 * are ordered once per open; the search, a chip's grid and the «New» list are P4's answers shown as they come.
 */
class SpiralCatalogPresenter(
    private val people: Int?,
    private val store: SpiralCatalogStore,
    private val introduction: SpiralCatalogIntroduction,
    private val agentsStore: AgentsStore,
    private val memory: SpiralCatalogMemory = SpiralCatalogMemory(),
    private val handOffs: SpiralCatalogHandOffs,
) : Presenter<SpiralCatalogState> {
    @Composable
    override fun present(): SpiralCatalogState {
        val scope = rememberCoroutineScope()
        // Read once per attempt for the flow's life: Back from a page finds it read
        LaunchedEffect(memory.attempt) {
            val attempt = memory.attempt
            if (memory.loadedAttempt == attempt) return@LaunchedEffect
            memory.load = null
            memory.load = store.load()
            memory.loadedAttempt = attempt
        }
        val load = memory.load
        // Unknown until read: the skeleton stays, so the catalogue never shows for a moment under a first visit's introduction
        LaunchedEffect(Unit) {
            if (memory.isIntroductionSeen != null) return@LaunchedEffect
            // A flag that can't be read shows the introduction again: never a reason to hide the catalogue
            memory.isIntroductionSeen = runCatchingExceptions { introduction.isSeen() }
                .onFailure { Timber.w(it, "The introduction's flag wasn't read") }
                .getOrDefault(false)
        }
        val isIntroductionSeen = memory.isIntroductionSeen
        var query by rememberSaveable { mutableStateOf("") }
        var selectedChip by rememberSaveable { mutableStateOf<String?>(null) }
        // What the person asked the agent to make, waiting for the picker's choice
        var describing by remember { mutableStateOf<String?>(null) }
        // The agents are shown while the catalogue is: it lives under its node, whose lifecycle is the flow's
        DisposableEffect(agentsStore) {
            val shown = agentsStore.show(AgentsResource.Spaces)
            onDispose { shown.close() }
        }
        val agents by remember(agentsStore) { agentsStore.read(AgentsResource.Spaces) }.collectAsState()
        val hasAgent = (agents as? AgentsRead.Loaded)?.value?.spaces.orEmpty().any { it.isPersonal && !it.agents.isNullOrEmpty() }
        // A read on its way or failed is no answer: never «no agent» (decision 129)
        val agentUnknown = when (agents) {
            AgentsRead.Loading -> AgentUnknown.Loading
            is AgentsRead.Failed -> AgentUnknown.Failed
            is AgentsRead.Loaded -> null
        }

        val catalog = (load as? SpiralCatalogLoad.Loaded)?.catalog
        val shelves = remember(catalog) { catalog?.let { Shelves.of(it, people) } }
        val found = remember(catalog, query, selectedChip) { catalog?.search(query, people, selectedChip) }
        val content = when {
            load == null || isIntroductionSeen == null -> CatalogContent.Loading
            load == SpiralCatalogLoad.NeedsUpdate -> CatalogContent.NeedsUpdate
            shelves == null -> CatalogContent.Failed
            found != null && found.isEmpty() -> CatalogContent.NoResults(query = query, offersAgent = hasAgent, agentUnknown = agentUnknown)
            found != null -> CatalogContent.Grid(found.toImmutableList())
            selectedChip != null -> CatalogContent.Grid(shelves.sections.firstOrNull { it.id == selectedChip }?.items.orEmpty().toImmutableList())
            else -> CatalogContent.Shelves(shelves.newItems, shelves.sections)
        }

        fun handle(event: SpiralCatalogEvent) {
            when (event) {
                SpiralCatalogEvent.Retry -> memory.attempt++
                // Closed once the flag is on disk, so a restart right after never shows it again; one that can't be kept closes it all the same
                SpiralCatalogEvent.SeeCatalogue -> scope.launch {
                    runCatchingExceptions { introduction.markSeen() }.onFailure { Timber.w(it, "The introduction's flag wasn't kept") }
                    memory.isIntroductionSeen = true
                }
                is SpiralCatalogEvent.Search -> query = event.query
                is SpiralCatalogEvent.SelectChip -> selectedChip = event.sectionId
                SpiralCatalogEvent.RetryAgents -> agentsStore.refresh(AgentsResource.Spaces)
                // «Describe a new one» (iOS `startNew(description:)`): one agent at once, several asked only now (RFC `chooseAgent`)
                is SpiralCatalogEvent.DescribeNew -> {
                    val agents = (CatalogAssistant.of(agents) as? CatalogAssistant.Available)?.agents ?: return
                    val agent = agents.singleOrNull()
                    if (agent != null) handOffs.startThread(agent.userId, SpiralThreadOpeners(words = event.query)) else describing = event.query
                }
                is SpiralCatalogEvent.PickAgent -> describing?.let { words ->
                    describing = null
                    handOffs.startThread(event.agent, SpiralThreadOpeners(words = words))
                }
                SpiralCatalogEvent.DismissPicker -> describing = null
            }
        }

        return SpiralCatalogState(
            showsIntroduction = isIntroductionSeen == false,
            introduction = shelves?.introduction ?: persistentListOf(),
            content = content,
            query = query,
            chips = shelves?.chips ?: persistentListOf(),
            selectedChip = selectedChip,
            hasAgent = hasAgent,
            agentPicker = describing?.let { (CatalogAssistant.of(agents) as? CatalogAssistant.Available)?.agents },
            eventSink = ::handle,
        )
    }
}

/** What a read catalogue shows for this room, asked of P4 once per open, so nothing moves under a reader. */
private class Shelves private constructor(catalog: SpiralCatalog, people: Int?) {
    val sections = catalog.sections(people).toImmutableList()
    val chips = sections.map { CatalogChip(it.id, it.title) }.toImmutableList()
    val newItems = catalog.newItems().toImmutableList()
    val introduction = catalog.introduction().toImmutableList()

    companion object {
        fun of(catalog: SpiralCatalog, people: Int?) = Shelves(catalog, people)
    }
}
