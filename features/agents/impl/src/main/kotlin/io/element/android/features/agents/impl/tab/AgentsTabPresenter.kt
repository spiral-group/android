/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.tab

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.zacsweers.metro.Inject
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.architecture.Presenter
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/**
 * The root of the Agents tab. It is drawn while the tab is selected and Home is on screen, and only then shows the spaces: each time
 * it comes into view it reads them again, as the way back from an agent's page does.
 */
@Inject
class AgentsTabPresenter(
    private val store: AgentsStore,
) : Presenter<AgentsTabState> {
    @Composable
    override fun present(): AgentsTabState {
        val coroutineScope = rememberCoroutineScope()
        val spaces by store.collectShown(AgentsResource.Spaces)
        LifecycleStartEffect(store) {
            store.refresh(AgentsResource.Spaces)
            onStopOrDispose {}
        }
        val pendingCount by store.needsActionCount.collectAsState()
        val line by store.syncLine.collectAsState()
        val content = remember(spaces) { spaces.toTabContent() }

        fun handleEvent(event: AgentsTabEvent) {
            when (event) {
                AgentsTabEvent.Retry -> coroutineScope.launch { store.reread(AgentsResource.Spaces) }
            }
        }

        return AgentsTabState(
            content = content,
            pendingCount = pendingCount,
            line = line,
            eventSink = ::handleEvent,
        )
    }
}

/** W5 § 2. Companies never reach the store, so a space here is the person's own. */
internal fun AgentsRead<AgentSpaces>.toTabContent(): AgentsTabContent = when (this) {
    AgentsRead.Loading -> AgentsTabContent.Loading
    is AgentsRead.Failed -> AgentsTabContent.Failure
    is AgentsRead.Loaded -> value.toTabContent()
}

private fun AgentSpaces.toTabContent(): AgentsTabContent {
    if (spaces.isEmpty() && isProvisioning) return AgentsTabContent.Provisioning
    val rows = buildList {
        if (spaces.isEmpty()) add(AgentsTabRow.AssistantPending)
        for (space in spaces) {
            val agents = space.agents
            if (agents == null) {
                // Never read: a failed read, or one on its way, which says so with a retry
                add(AgentsTabRow.SpaceFailed(space.id))
                continue
            }
            val shown = agents.filter { it.lifecycle != AgentLifecycle.Archived }
            shown.forEach { add(AgentsTabRow.Agent(it)) }
            if (space.isPersonal && shown.isEmpty()) add(AgentsTabRow.AssistantPending)
        }
    }
    return AgentsTabContent.Loaded(rows.distinctBy { it.key }.toImmutableList())
}
