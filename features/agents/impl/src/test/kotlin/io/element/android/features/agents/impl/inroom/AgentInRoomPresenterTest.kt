/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.inroom

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.features.roomtools.test.FakeRoomToolsWriter
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anAgentRoom
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AgentInRoomPresenterTest {
    private val room = RoomId("!club:spiral.md")
    private val ownerDm = RoomId("!dm:spiral.md")
    private val tool = AgentRoomTool("t1", RoomToolKind.Simplify, ToolMoment.Messages, AudienceScope.Anyone, persistentListOf())
    private val store = FakeAgentsStore()
    private val left = mutableListOf<Pair<AgentId, RoomId>>()
    private var leaveResult: AgentsResult<Unit> = AgentsResult.Success(Unit)
    private val repository = FakeAgentsRepository(
        leaveRoomResult = { id, roomId ->
            left += id to roomId
            leaveResult
        },
    )
    private val client = FakeMatrixClient(
        roomListService = FakeRoomListService(
            allRooms = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(aRoomSummary(roomId = room, name = "Book club"))))
        )
    ).apply { givenFindDmResult(Result.success(ownerDm)) }
    private val opened = mutableListOf<RoomId>()
    private var closes = 0
    private val navigator = object : AgentInRoomNavigator {
        override fun openChat(roomId: RoomId) {
            opened += roomId
        }

        override fun openTools(target: AgentToolsTarget) = Unit

        override fun close() {
            closes++
        }
    }

    private fun givenAgent() = store.givenLoaded(
        AgentsResource.Agent(AN_AGENT_ID),
        anAgentPage(rooms = listOf(anAgentRoom(roomId = room, tools = persistentListOf(tool)), anAgentRoom(roomId = ownerDm, isDm = true))),
    )

    @Test
    fun `nothing shows before the agent is read, then the chat by its name here, the agent's tools there and Remove`() = runTest {
        createPresenter().testOnScreen {
            assertThat(awaitLast().content).isEqualTo(AgentInRoomContent.Loading)
            givenAgent()
            val loaded = awaitLast().content as AgentInRoomContent.Loaded
            assertThat(loaded.title).isEqualTo(AgentRoomTitle.Name("Book club"))
            assertThat(loaded.agentName).isEqualTo("Ann's assistant")
            assertThat(loaded.tools).containsExactly(AgentInRoomTool(tool, row = null))
            assertThat(loaded.canRemove).isTrue()
            awaitLast().eventSink(AgentInRoomEvent.OpenChat)
            assertThat(opened).containsExactly(room)
        }
    }

    @Test
    fun `the owner's own chat with the agent is called so, and the agent can't be taken out of it`() = runTest {
        givenAgent()
        createPresenter(roomId = ownerDm).testOnScreen {
            val state = awaitLast()
            val loaded = state.content as AgentInRoomContent.Loaded
            assertThat(loaded.title).isEqualTo(AgentRoomTitle.OwnerDm)
            assertThat(loaded.canRemove).isFalse()
            state.eventSink(AgentInRoomEvent.Remove)
            assertThat(awaitLast().remove).isEqualTo(AgentInRoomRemove.Idle)
            assertThat(left).isEmpty()
        }
    }

    @Test
    fun `Remove asks first, is sent once, and the page goes on the server's yes with the agent read again`() = runTest {
        givenAgent()
        createPresenter().testOnScreen {
            val state = awaitLast()
            state.eventSink(AgentInRoomEvent.ConfirmRemove)
            assertThat(left).isEmpty()
            state.eventSink(AgentInRoomEvent.Remove)
            val confirming = awaitLast()
            assertThat(confirming.remove).isEqualTo(AgentInRoomRemove.Confirming)
            confirming.eventSink(AgentInRoomEvent.ConfirmRemove)
            confirming.eventSink(AgentInRoomEvent.ConfirmRemove)
            awaitLast()
            assertThat(left).containsExactly(AN_AGENT_ID to room)
            assertThat(closes).isEqualTo(1)
            assertThat(store.reread).containsAtLeast(AgentsResource.Agent(AN_AGENT_ID), AgentsResource.Spaces)
        }
    }

    @Test
    fun `when it can't be told whether this is the owner's own chat, Remove isn't offered`() = runTest {
        givenAgent()
        client.givenFindDmResult(Result.failure(IllegalStateException("no store")))
        createPresenter().testOnScreen {
            val state = awaitLast()
            val loaded = state.content as AgentInRoomContent.Loaded
            assertThat(loaded.canRemove).isFalse()
            state.eventSink(AgentInRoomEvent.Remove)
            assertThat(awaitLast().remove).isEqualTo(AgentInRoomRemove.Idle)
        }
    }

    @Test
    fun `a Remove left on its way still lands, and the agent and the tab are read again`() = runTest {
        givenAgent()
        val gate = CompletableDeferred<Unit>()
        val gated = object : AgentsRepository by repository {
            override suspend fun leaveRoom(id: AgentId, roomId: RoomId): AgentsResult<Unit> {
                gate.await()
                return repository.leaveRoom(id, roomId)
            }
        }
        createPresenter(gated).testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.Remove)
            awaitLast().eventSink(AgentInRoomEvent.ConfirmRemove)
            assertThat(awaitLast().remove).isEqualTo(AgentInRoomRemove.Removing)
        }
        // The page is gone; its request isn't
        gate.complete(Unit)
        delay(100)
        assertThat(left).containsExactly(AN_AGENT_ID to room)
        assertThat(store.reread).containsAtLeast(AgentsResource.Agent(AN_AGENT_ID), AgentsResource.Spaces)
    }

    @Test
    fun `a Remove that failed says so, the page stays and nothing is sent again by itself`() = runTest {
        givenAgent()
        leaveResult = AgentsResult.Failure(AgentsError.Server(500))
        createPresenter().testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.Remove)
            awaitLast().eventSink(AgentInRoomEvent.ConfirmRemove)
            val failed = awaitLast()
            assertThat(failed.remove).isEqualTo(AgentInRoomRemove.Failed)
            assertThat(closes).isEqualTo(0)
            failed.eventSink(AgentInRoomEvent.CancelRemove)
            assertThat(awaitLast().remove).isEqualTo(AgentInRoomRemove.Idle)
            assertThat(left).hasSize(1)
        }
    }

    @Test
    fun `an agent that couldn't be read is an error with Retry, never an empty chat`() = runTest {
        store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Transport))
        createPresenter().testOnScreen {
            val failed = awaitLast()
            assertThat(failed.content).isEqualTo(AgentInRoomContent.Failed)
            failed.eventSink(AgentInRoomEvent.Retry)
            awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
            assertThat(closes).isEqualTo(0)
        }
    }

    @Test
    fun `an agent no longer in the chat, or gone, closes the page`() = runTest {
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(rooms = listOf(anAgentRoom(roomId = ownerDm))))
        createPresenter().testOnScreen {
            assertThat(awaitLast().content).isEqualTo(AgentInRoomContent.Gone)
            assertThat(closes).isEqualTo(1)
            store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.NotFound))
            assertThat(awaitLast().content).isEqualTo(AgentInRoomContent.Gone)
        }
    }

    private fun TestScope.createPresenter(agentsRepository: AgentsRepository = repository, roomId: RoomId = room) =
        AgentInRoomPresenter(
            agentId = AN_AGENT_ID,
            roomId = roomId,
            navigator = navigator,
            store = store,
            repository = agentsRepository,
            matrixClient = client,
            writer = FakeRoomToolsWriter(),
            rules = FakeRoomToolsRules(),
            sessionCoroutineScope = backgroundScope,
        )

    private var last: AgentInRoomState? = null

    private suspend fun AgentInRoomPresenter.testOnScreen(block: suspend TurbineTestContext<AgentInRoomState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            block()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<AgentInRoomState>.awaitLast(): AgentInRoomState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }
}
