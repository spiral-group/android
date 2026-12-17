/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.chats

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.impl.detail.AgentChatRow
import io.element.android.features.agents.impl.detail.AgentChatsState
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anAgentRoom
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AgentChatListPresenterTest {
    private val store = FakeAgentsStore()
    private val ownDm = RoomId("!own:spiral.md")
    private val summaries = MutableStateFlow(listOf(aRoomSummary(roomId = RoomId("!named:spiral.md"), name = "Book club")))
    private val client = FakeMatrixClient(roomListService = FakeRoomListService(allRooms = FakeDynamicRoomList(summaries = summaries)))
        .apply { givenFindDmResult(Result.success(ownDm)) }

    @Test
    fun `as many placeholder rows as the card counts, then the chats by the room title rule`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(spaces = listOf(anAgentSpace(agents = listOf(anAgentCard(roomCount = 3))))))
        createAgentChatListPresenter().testOnScreen {
            assertThat(awaitLast().chats).isEqualTo(AgentChatsState.Loading(3))
            assertThat(store.shown).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
            store.givenLoaded(
                AgentsResource.Agent(AN_AGENT_ID),
                anAgentPage(rooms = listOf(anAgentRoom(roomId = ownDm, isDm = true), anAgentRoom(roomId = RoomId("!named:spiral.md")))),
            )
            assertThat(awaitLast().chats).isEqualTo(
                AgentChatsState.Rows(
                    persistentListOf(
                        AgentChatRow(ownDm, AgentRoomTitle.OwnerDm, isDm = true, tools = persistentListOf()),
                        AgentChatRow(RoomId("!named:spiral.md"), AgentRoomTitle.Name("Book club"), isDm = false, tools = persistentListOf()),
                    )
                )
            )
        }
    }

    @Test
    fun `without a card no placeholder row is made up`() = runTest {
        createAgentChatListPresenter().testOnScreen {
            assertThat(awaitLast().chats).isEqualTo(AgentChatsState.Loading(0))
        }
    }

    @Test
    fun `no chats, and a failure with Retry`() = runTest {
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(rooms = emptyList()))
        createAgentChatListPresenter().testOnScreen {
            assertThat(awaitLast().chats).isEqualTo(AgentChatsState.Empty)
            store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Transport))
            val failed = awaitLast()
            assertThat(failed.chats).isEqualTo(AgentChatsState.Failed)
            assertThat(failed.isGone).isFalse()
            failed.eventSink(AgentChatListEvent.Retry)
            awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
        }
    }

    @Test
    fun `an agent that answers 404 is gone, and the tab reads its spaces again`() = runTest {
        store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.NotFound))
        createAgentChatListPresenter().testOnScreen {
            assertThat(awaitLast().isGone).isTrue()
            assertThat(store.refreshed).contains(AgentsResource.Spaces)
        }
    }

    private var last: AgentChatListState? = null

    private suspend fun AgentChatListPresenter.testOnScreen(block: suspend TurbineTestContext<AgentChatListState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED), block)
    }

    private suspend fun TurbineTestContext<AgentChatListState>.awaitLast(): AgentChatListState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }

    private fun createAgentChatListPresenter() = AgentChatListPresenter(
        agentId = AN_AGENT_ID,
        store = store,
        matrixClient = client,
    )
}
