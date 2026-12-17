/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.tab

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AgentsTabPresenterTest {
    private val store = FakeAgentsStore()

    @Test
    fun `the spaces are shown while the tab is started, and read again each time it comes into view`() = runTest {
        val lifecycleOwner = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        createAgentsTabPresenter().testWithLifecycleOwner(lifecycleOwner) {
            assertThat(awaitItem().content).isEqualTo(AgentsTabContent.Loading)
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)
            assertThat(store.refreshed).containsExactly(AgentsResource.Spaces)
            // A page pushed over Home
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            assertThat(store.shown).isEmpty()
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)
            assertThat(store.refreshed).containsExactly(AgentsResource.Spaces, AgentsResource.Spaces)
        }
    }

    @Test
    fun `a first read that failed is the failure, and Retry reads again`() = runTest {
        store.givenRead(AgentsResource.Spaces, AgentsRead.Failed(AgentsError.Transport))
        createAgentsTabPresenter().testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            val state = awaitItem()
            assertThat(state.content).isEqualTo(AgentsTabContent.Failure)
            state.eventSink(AgentsTabEvent.Retry)
            testScheduler.advanceUntilIdle()
            assertThat(store.reread).containsExactly(AgentsResource.Spaces)
        }
    }

    @Test
    fun `the count and the line are the store's, and a count never read is none`() = runTest {
        createAgentsTabPresenter().testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            assertThat(awaitItem().pendingCount).isNull()
            store.needsActionCount.value = 0
            assertThat(awaitItem().pendingCount).isEqualTo(0)
            store.needsActionCount.value = 3
            assertThat(awaitItem().pendingCount).isEqualTo(3)
            store.syncLine.value = SyncLine.NoConnection
            assertThat(awaitItem().line).isEqualTo(SyncLine.NoConnection)
        }
    }

    @Test
    fun `no space while the assistant is set up is provisioning`() {
        val content = AgentsRead.Loaded(someAgentSpaces(spaces = emptyList(), isProvisioning = true), isStale = false).toTabContent()
        assertThat(content).isEqualTo(AgentsTabContent.Provisioning)
    }

    @Test
    fun `no space and nothing set up is the assistant on its way, never a blank list`() {
        val content = AgentsRead.Loaded(someAgentSpaces(spaces = emptyList()), isStale = false).toTabContent()
        assertThat(rows(content)).containsExactly(AgentsTabRow.AssistantPending)
    }

    @Test
    fun `the personal space without an agent is the assistant on its way`() {
        val archived = anAgentCard(lifecycle = AgentLifecycle.Archived)
        val content = AgentsRead.Loaded(someAgentSpaces(spaces = listOf(anAgentSpace(agents = listOf(archived)))), isStale = false)
            .toTabContent()
        assertThat(rows(content)).containsExactly(AgentsTabRow.AssistantPending)
    }

    @Test
    fun `archived agents are left out, the others are listed in order, paused or not`() {
        val first = anAgentCard(id = AgentId.of("A"), isPaused = true)
        val archived = anAgentCard(id = AgentId.of("B"), lifecycle = AgentLifecycle.Archived)
        val suspended = anAgentCard(id = AgentId.of("C"), lifecycle = AgentLifecycle.Suspended)
        val content = AgentsRead.Loaded(someAgentSpaces(spaces = listOf(anAgentSpace(agents = listOf(first, archived, suspended)))), false)
            .toTabContent()
        assertThat(rows(content)).containsExactly(AgentsTabRow.Agent(first), AgentsTabRow.Agent(suspended)).inOrder()
    }

    @Test
    fun `a space never read is a row that reads again, one read before keeps its agents`() {
        val held = anAgentCard()
        val spaces = someAgentSpaces(
            spaces = listOf(
                anAgentSpace(id = "never", isPersonal = false, agents = null),
                anAgentSpace(id = "held", agents = listOf(held)),
            ),
            failedSpaceIds = setOf("never", "held"),
        )
        val content = AgentsRead.Loaded(spaces, isStale = false).toTabContent()
        assertThat(rows(content)).containsExactly(AgentsTabRow.SpaceFailed("never"), AgentsTabRow.Agent(held)).inOrder()
    }

    @Test
    fun `a failure after a value keeps the value`() {
        // The store says Failed only when nothing is held
        val content = AgentsRead.Loaded(someAgentSpaces(), isStale = true).toTabContent()
        assertThat(rows(content)).containsExactly(AgentsTabRow.Agent(anAgentCard()))
    }

    private fun rows(content: AgentsTabContent) = (content as AgentsTabContent.Loaded).rows

    private fun createAgentsTabPresenter() = AgentsTabPresenter(store = store)
}
