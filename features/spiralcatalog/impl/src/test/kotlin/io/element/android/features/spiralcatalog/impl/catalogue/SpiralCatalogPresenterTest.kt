/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcatalog.impl.data.DataStoreSpiralCatalogIntroduction
import io.element.android.features.spiralcatalog.impl.data.DefaultSpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.data.PreferencesFile
import io.element.android.features.spiralcatalog.impl.data.RecordingSpiralCatalogTitles
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogIntroduction
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.fishing
import io.element.android.features.spiralcatalog.impl.foundForBattleOnTwo
import io.element.android.features.spiralcatalog.impl.foundForWhos
import io.element.android.features.spiralcatalog.impl.introductionThree
import io.element.android.features.spiralcatalog.impl.newItems
import io.element.android.features.spiralcatalog.impl.post.RecordingHandOffs
import io.element.android.features.spiralcatalog.impl.shelvesForTwo
import io.element.android.features.spiralcatalog.impl.shelvesInTheCataloguesOrder
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogParse
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogSection
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalog
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalogs
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * I7 rows 2, 3, 6, 7 and 8: the catalogue screen's states, its introduction, chips and search. Every shelf, order, search result and
 * «New» list is P4's answer, canned from its vectors (CatalogVectorAnswers.kt); the presenter shows them as they come and decides none.
 */
class SpiralCatalogPresenterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val agentsStore = FakeAgentsStore()
    private val file by lazy { PreferencesFile(folder.root) }

    @After
    fun tearDown() {
        server.shutdown()
        runBlocking { file.close() }
    }

    // Rows 2 and 3: through the real store, over a fake server

    @Test
    fun `a newer index format asks for an update`() = runTest {
        server.enqueue(MockResponse().setBody("""{"runtime":"2","sections":[],"items":[]}"""))
        val catalogs = FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.NewerFormat })

        presenter(store = fetchingStore(catalogs)).test {
            assertThat(awaitContent { it != CatalogContent.Loading }).isEqualTo(CatalogContent.NeedsUpdate)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an index P4 can't read is a failed load`() = runTest {
        server.enqueue(MockResponse().setBody("""{"runtime":"1","""))
        val catalogs = FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.Unreadable })

        presenter(store = fetchingStore(catalogs)).test {
            assertThat(awaitContent { it != CatalogContent.Loading }).isEqualTo(CatalogContent.Failed)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a status that isn't 2xx shows Failed, and Retry loads`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody(INDEX))
        val catalogs = FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.Read(loadedCatalog()) })

        presenter(store = fetchingStore(catalogs)).test {
            assertWithMessage("it opens on the skeleton").that(awaitItem().content).isEqualTo(CatalogContent.Loading)
            val failed = awaitState { it.content != CatalogContent.Loading }
            assertThat(failed.content).isEqualTo(CatalogContent.Failed)

            failed.eventSink(SpiralCatalogEvent.Retry)

            assertThat(awaitContent { it is CatalogContent.Shelves }).isEqualTo(shelves(shelvesForTwo))
            assertThat(server.requestCount).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `no network shows Failed, and Retry loads`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setBody(INDEX))
        val catalogs = FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.Read(loadedCatalog()) })

        presenter(store = fetchingStore(catalogs)).test {
            val failed = awaitState { it.content != CatalogContent.Loading }
            assertThat(failed.content).isEqualTo(CatalogContent.Failed)

            failed.eventSink(SpiralCatalogEvent.Retry)

            assertThat(awaitContent { it is CatalogContent.Shelves }).isInstanceOf(CatalogContent.Shelves::class.java)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Row 6: the introduction, once per install

    @Test
    fun `the first visit shows the introduction with P4's three`() = runTest {
        presenter(introduction = DataStoreSpiralCatalogIntroduction(file.dataStore)).test {
            val state = awaitState { it.content is CatalogContent.Shelves && it.introduction.isNotEmpty() }
            assertThat(state.showsIntroduction).isTrue()
            assertThat(state.introduction).containsExactlyElementsIn(introductionThree).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `«See the catalogue» closes the introduction, and it never shows again, after a restart too`() = runTest {
        presenter(introduction = DataStoreSpiralCatalogIntroduction(file.dataStore)).test {
            val first = awaitState { it.showsIntroduction }
            first.eventSink(SpiralCatalogEvent.SeeCatalogue)
            assertThat(awaitState { !it.showsIntroduction }.showsIntroduction).isFalse()
            cancelAndIgnoreRemainingEvents()
        }

        val afterRestart = DataStoreSpiralCatalogIntroduction(file.restart())
        presenter(introduction = afterRestart).test {
            val states = consumeItemsUntilPredicate { it.content is CatalogContent.Shelves }
            assertWithMessage("not even for a moment").that(states.map { it.showsIntroduction }).doesNotContain(true)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Row 8: chips and shelves

    @Test
    fun `«All» shows the New slider over the shelves, in P4's order for the room's people`() = runTest {
        val catalog = loadedCatalog()
        presenter(people = 2, store = FakeSpiralCatalogStore(catalog)).test {
            val state = awaitState { it.content is CatalogContent.Shelves }
            assertThat(state.content).isEqualTo(shelves(shelvesForTwo))
            assertThat(state.selectedChip).isNull()
            assertThat(catalog.sectionsAsked).contains(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an unknown count of people keeps the catalogue's order`() = runTest {
        val catalog = loadedCatalog()
        presenter(people = null, store = FakeSpiralCatalogStore(catalog)).test {
            val state = awaitState { it.content is CatalogContent.Shelves }
            assertThat((state.content as CatalogContent.Shelves).sections).isEqualTo(shelvesInTheCataloguesOrder)
            assertThat(catalog.sectionsAsked.toSet()).containsExactly(null)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the chips are one per shelf, in the shelves' order`() = runTest {
        presenter(people = 2).test {
            val state = awaitState { it.content is CatalogContent.Shelves }
            assertThat(state.chips).containsExactlyElementsIn(shelvesForTwo.map { CatalogChip(it.id, it.title) }).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a chip shows its shelf as a grid without the New slider, and «All» brings both back`() = runTest {
        presenter(people = 2).test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.SelectChip("record"))

            val chosen = awaitState { it.selectedChip == "record" && it.content is CatalogContent.Grid }
            assertThat(chosen.content).isEqualTo(grid(listOf(fishing)))

            chosen.eventSink(SpiralCatalogEvent.SelectChip(null))

            val all = awaitState { it.selectedChip == null && it.content is CatalogContent.Shelves }
            assertThat(all.content).isEqualTo(shelves(shelvesForTwo))
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Row 7: search

    @Test
    fun `a search shows what P4 found, in its order, as a grid`() = runTest {
        val catalog = loadedCatalog()
        presenter(people = 3, store = FakeSpiralCatalogStore(catalog)).test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.Search("who's"))

            val found = awaitState { it.query == "who's" && it.content is CatalogContent.Grid }
            assertThat(found.content).isEqualTo(grid(foundForWhos))
            assertThat(catalog.searches.last()).isEqualTo(Triple("who's", 3, null))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a search under a chip asks P4 for that shelf only`() = runTest {
        val catalog = loadedCatalog()
        presenter(people = 2, store = FakeSpiralCatalogStore(catalog)).test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.SelectChip("two"))
            awaitState { it.selectedChip == "two" }.eventSink(SpiralCatalogEvent.Search("battle"))

            val found = awaitState { it.query == "battle" && it.content is CatalogContent.Grid }
            assertThat(found.content).isEqualTo(grid(foundForBattleOnTwo))
            assertThat(catalog.searches.last()).isEqualTo(Triple("battle", 2, "two"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a cleared search brings the shelves back`() = runTest {
        presenter(people = 2).test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.Search("who's"))
            awaitState { it.content is CatalogContent.Grid }.eventSink(SpiralCatalogEvent.Search(""))

            val cleared = awaitState { it.query.isEmpty() && it.content is CatalogContent.Shelves }
            assertThat(cleared.content).isEqualTo(shelves(shelvesForTwo))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `nothing found, with the person's agent, offers «The agent will make “q”»`() = runTest {
        agentsStore.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(anAgentCard())))))
        presenter(people = 2).test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.Search("xyz"))

            val none = awaitState { (it.content as? CatalogContent.NoResults)?.offersAgent == true }
            assertThat(none.content).isEqualTo(CatalogContent.NoResults(query = "xyz", offersAgent = true))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `nothing found, without an agent, shows the hint`() = runTest {
        agentsStore.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = emptyList()))))
        presenter(people = 2).test {
            awaitState { it.content is CatalogContent.Shelves }.eventSink(SpiralCatalogEvent.Search("xyz"))

            val none = awaitState { it.content is CatalogContent.NoResults }
            // Let the agents' read settle: the answer must stay the hint
            val settled = consumeItemsUntilTimeout().lastOrNull() ?: none
            assertThat(settled.content).isEqualTo(CatalogContent.NoResults(query = "xyz", offersAgent = false))
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun presenter(
        people: Int? = 2,
        store: SpiralCatalogStore = FakeSpiralCatalogStore(loadedCatalog()),
        introduction: SpiralCatalogIntroduction = FakeSpiralCatalogIntroduction(isSeen = true),
    ) = SpiralCatalogPresenter(people = people, store = store, introduction = introduction, agentsStore = agentsStore, handOffs = RecordingHandOffs())

    private fun fetchingStore(catalogs: FakeSpiralCatalogs) = DefaultSpiralCatalogStore(
        okHttpClient = { OkHttpClient() },
        dispatchers = CoroutineDispatchers(io = Dispatchers.IO, computation = Dispatchers.IO, main = Dispatchers.IO),
        baseUrl = server.url("/catalog/"),
        catalogs = catalogs,
        languages = { listOf("en") },
        titles = RecordingSpiralCatalogTitles(),
    )

    /**
     * P4's answers for «today's catalogue, read in English», cut to the fixture's twelve. A question the vectors don't answer fails the
     * test, so the fake holds no rule of its own.
     */
    private fun loadedCatalog() = FakeSpiralCatalog(
        sectionsResult = { people -> if (people == 2) shelvesForTwo else shelvesInTheCataloguesOrder },
        searchResult = { query, _, section ->
            when (query to section) {
                "" to null, "" to "two", "" to "record" -> null
                "who's" to null -> foundForWhos
                "battle" to "two" -> foundForBattleOnTwo
                "xyz" to null -> emptyList()
                else -> error("no vector answers search($query, $section)")
            }
        },
        introductionResult = { introductionThree },
        newItemsResult = { newItems },
        titlesJsonResult = { "{}" },
    )

    private fun shelves(sections: List<SpiralCatalogSection>) = CatalogContent.Shelves(newItems.toImmutableList(), sections.toImmutableList())

    private fun grid(items: List<SpiralCatalogItem>) = CatalogContent.Grid(items.toImmutableList())

    private suspend fun TurbineTestContext<SpiralCatalogState>.awaitState(predicate: (SpiralCatalogState) -> Boolean): SpiralCatalogState =
        consumeItemsUntilPredicate(predicate = predicate).last().also { assertWithMessage("no state matched").that(predicate(it)).isTrue() }

    private suspend fun TurbineTestContext<SpiralCatalogState>.awaitContent(predicate: (CatalogContent) -> Boolean): CatalogContent =
        awaitState { predicate(it.content) }.content

    private companion object {
        const val INDEX = """{"version":1,"runtime":"1","sections":[],"items":[]}"""
    }
}

/** A store whose catalogue is already read. */
class FakeSpiralCatalogStore(private val catalog: FakeSpiralCatalog) : SpiralCatalogStore {
    override suspend fun load() = SpiralCatalogLoad.Loaded(catalog)

    override suspend fun still(item: SpiralCatalogItem): ByteArray? = null

    override suspend fun module(item: SpiralCatalogItem): ByteArray? = null
}

class FakeSpiralCatalogIntroduction(private var isSeen: Boolean) : SpiralCatalogIntroduction {
    override suspend fun isSeen() = isSeen

    override suspend fun markSeen() {
        isSeen = true
    }
}
