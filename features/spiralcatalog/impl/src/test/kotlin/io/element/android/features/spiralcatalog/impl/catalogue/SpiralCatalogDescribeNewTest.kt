/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcatalog.impl.post.RecordingHandOffs
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalog
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Lane a's hand-over to I7b: «The agent will make "q"», offered when a search found nothing and the person has an agent (row 7), hands the
 * query to I6 as «Describe a new one» (I7 § 1.3; iOS `startNew(description:)`): a thread with the agent whose first words are the query.
 */
class SpiralCatalogDescribeNewTest {
    private val ann = anAgentCard(userId = UserId("@assistant-ann:server.org"))
    private val agentsStore = FakeAgentsStore().apply {
        givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))
    }
    private val handOffs = RecordingHandOffs()

    @Test
    fun `the agent will make what a search didn't find, from the query as the person's words`() = runTest {
        val catalog = FakeSpiralCatalog(
            sectionsResult = { emptyList() },
            searchResult = { query, _, _ -> if (query == "a quiz about cats") emptyList() else null },
            introductionResult = { emptyList() },
            newItemsResult = { emptyList() },
        )
        SpiralCatalogPresenter(
            people = 2,
            store = FakeSpiralCatalogStore(catalog),
            introduction = FakeSpiralCatalogIntroduction(isSeen = true),
            agentsStore = agentsStore,
            handOffs = handOffs,
        ).test {
            consumeItemsUntilPredicate { it.content is CatalogContent.Shelves }.last().eventSink(SpiralCatalogEvent.Search("a quiz about cats"))
            val noResults = consumeItemsUntilPredicate { (it.content as? CatalogContent.NoResults)?.offersAgent == true }.last()

            noResults.eventSink(SpiralCatalogEvent.DescribeNew("a quiz about cats"))
            consumeItemsUntilTimeout()

            assertThat(handOffs.threads).containsExactly(ann.userId to SpiralThreadOpeners(words = "a quiz about cats"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Decision 3 of lane I7b: several agents are a picker, as iOS's `chooseAgent`
    @Test
    fun `with several agents, the agent picked makes what the search didn't find`() = runTest {
        val bob = anAgentCard(userId = UserId("@assistant-bob:server.org"), displayName = "Bob")
        agentsStore.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann, bob)))))
        val catalog = FakeSpiralCatalog(
            sectionsResult = { emptyList() },
            searchResult = { query, _, _ -> if (query == "a quiz about cats") emptyList() else null },
            introductionResult = { emptyList() },
            newItemsResult = { emptyList() },
        )
        SpiralCatalogPresenter(
            people = 2,
            store = FakeSpiralCatalogStore(catalog),
            introduction = FakeSpiralCatalogIntroduction(isSeen = true),
            agentsStore = agentsStore,
            handOffs = handOffs,
        ).test {
            consumeItemsUntilPredicate { it.content is CatalogContent.Shelves }.last().eventSink(SpiralCatalogEvent.DescribeNew("a quiz about cats"))
            val picking = consumeItemsUntilPredicate { it.agentPicker != null }.last()
            assertThat(picking.agentPicker).containsExactly(ann, bob).inOrder()
            assertThat(handOffs.threads).isEmpty()

            picking.eventSink(SpiralCatalogEvent.PickAgent(bob.userId))
            consumeItemsUntilTimeout()

            assertThat(handOffs.threads).containsExactly(bob.userId to SpiralThreadOpeners(words = "a quiz about cats"))
            cancelAndIgnoreRemainingEvents()
        }
    }
}
