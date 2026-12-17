/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.tab

import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.architecture.Presenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentsHomeTabTest {
    private val store = FakeAgentsStore()

    @Test
    fun `the tab is Agents, without a floating button`() {
        val tab = createTab()
        assertThat(tab.tab).isEqualTo(HomeTab.Agents)
        assertThat(tab.fab).isNull()
    }

    @Test
    fun `the badge is what waits, and nothing before it was read`() = runTest {
        val tab = createTab()
        assertThat(tab.badgeCount.first()).isEqualTo(0)
        store.needsActionCount.value = 4
        assertThat(tab.badgeCount.first()).isEqualTo(4)
    }

    @Test
    fun `Home built reads the spaces, and shows what waits for as long as Home lives`() = runTest {
        val tab = createTab()
        val homeScope = CoroutineScope(coroutineContext + Job())
        tab.onHomeBuilt(homeScope)
        runCurrent()
        assertThat(store.refreshed).containsExactly(AgentsResource.Spaces)
        assertThat(store.shown).containsExactly(AgentsResource.NeedsAction)
        homeScope.cancel()
        runCurrent()
        assertThat(store.shown).isEmpty()
    }

    private fun createTab() = AgentsHomeTab(
        store = store,
        presenter = Presenter { anAgentsTabState() },
    )
}
