/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.introductionThree
import io.element.android.features.spiralcatalog.impl.newItems
import io.element.android.features.spiralcatalog.impl.post.RecordingHandOffs
import io.element.android.features.spiralcatalog.impl.shelvesForTwo
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalog
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The review's I7a defects 1 and 6: Back from a template's page finds the catalogue read, without a second fetch; and the person's agents
 * not known yet, or not read, are never «no agent» (iOS's `agentUnknown`, decision 129).
 */
class SpiralCatalogMemoryTest {
    private val agentsStore = FakeAgentsStore()

    @Test
    fun `back from a page, the catalogue shows as it was, read once`() = runTest {
        val store = CountingStore()
        val memory = SpiralCatalogMemory()

        presenter(store, memory).test {
            awaitState { it.content is CatalogContent.Shelves }
            cancelAndIgnoreRemainingEvents()
        }
        // A page covered the catalogue: its screen went away, the flow and its memory stayed
        presenter(store, memory).test {
            assertThat(awaitItem().content).isInstanceOf(CatalogContent.Shelves::class.java)
            assertThat(consumeItemsUntilTimeout().map { it.content }).doesNotContain(CatalogContent.Loading)
        }

        assertThat(store.loads).isEqualTo(1)
    }

    @Test
    fun `a retry reads the catalogue again`() = runTest {
        val store = CountingStore()
        val memory = SpiralCatalogMemory()

        presenter(store, memory).test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.Retry)
            consumeItemsUntilTimeout()
        }

        assertThat(store.loads).isEqualTo(2)
    }

    @Test
    fun `nothing found while the agents are still read offers nothing and hints nothing`() = runTest {
        agentsStore.givenRead(AgentsResource.Spaces, AgentsRead.Loading)

        presenter().test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.Search("xyz"))

            val none = awaitState { it.content is CatalogContent.NoResults }
            assertThat(none.content).isEqualTo(CatalogContent.NoResults(query = "xyz", offersAgent = false, agentUnknown = AgentUnknown.Loading))
            assertThat(none.hasAgent).isFalse()
        }
    }

    @Test
    fun `nothing found when the agents couldn't be read is not «no agent», and Retry reads them again`() = runTest {
        agentsStore.givenRead(AgentsResource.Spaces, AgentsRead.Failed(AgentsError.Server(503)))

        presenter().test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.Search("xyz"))

            val none = awaitState { it.content is CatalogContent.NoResults }
            assertThat(none.content).isEqualTo(CatalogContent.NoResults(query = "xyz", offersAgent = false, agentUnknown = AgentUnknown.Failed))

            none.eventSink(SpiralCatalogEvent.RetryAgents)
            assertThat(agentsStore.refreshed).contains(AgentsResource.Spaces)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun presenter(store: SpiralCatalogStore = CountingStore(), memory: SpiralCatalogMemory = SpiralCatalogMemory()) =
        SpiralCatalogPresenter(
            people = 2,
            store = store,
            introduction = FakeSpiralCatalogIntroduction(isSeen = true),
            agentsStore = agentsStore,
            memory = memory,
            handOffs = RecordingHandOffs(),
        )

    private suspend fun TurbineTestContext<SpiralCatalogState>.awaitState(predicate: (SpiralCatalogState) -> Boolean): SpiralCatalogState =
        consumeItemsUntilPredicate(predicate = predicate).last().also { assertWithMessage("no state matched").that(predicate(it)).isTrue() }
}

/** P4's answers for two people, and a count of the catalogue's reads. */
private class CountingStore : SpiralCatalogStore {
    var loads = 0

    private val catalog = FakeSpiralCatalog(
        sectionsResult = { shelvesForTwo },
        searchResult = { query, _, _ -> if (query.isEmpty()) null else emptyList() },
        introductionResult = { introductionThree },
        newItemsResult = { newItems },
    )

    override suspend fun load(): SpiralCatalogLoad {
        loads++
        return SpiralCatalogLoad.Loaded(catalog)
    }

    override suspend fun still(item: SpiralCatalogItem): ByteArray? = null

    override suspend fun module(item: SpiralCatalogItem): ByteArray? = null
}
