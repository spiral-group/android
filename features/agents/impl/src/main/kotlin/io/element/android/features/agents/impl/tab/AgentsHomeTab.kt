/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.tab

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.SessionScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The Agents tab of Home. Its badge is what waits for the person, read for as long as Home lives and not only while the tab is open
 * (W5 § 1); the spaces are read when Home is built, so that the tab's first visit doesn't wait for them.
 */
@SingleIn(SessionScope::class)
@ContributesIntoSet(SessionScope::class)
class AgentsHomeTab(
    private val store: AgentsStore,
    private val presenter: Presenter<AgentsTabState>,
) : HomeTabContribution {
    override val tab = HomeTab.Agents
    override val badgeCount: Flow<Int> = store.needsActionCount.map { it ?: 0 }
    override val fab: HomeTabFab? = null

    override fun onHomeBuilt(homeScope: CoroutineScope) {
        store.refresh(AgentsResource.Spaces)
        homeScope.launch {
            val shown = store.show(AgentsResource.NeedsAction)
            try {
                awaitCancellation()
            } finally {
                shown.close()
            }
        }
    }

    @Composable
    override fun Render(scope: HomeTabScope, modifier: Modifier) {
        AgentsTabView(
            state = presenter.present(),
            scope = scope,
            onAgentClick = { scope.open(HomeRoute.Agents(AgentsInitialTarget.Agent(it.id))) },
            onBellClick = { scope.open(HomeRoute.Agents(AgentsInitialTarget.Hub)) },
            modifier = modifier,
        )
    }
}
