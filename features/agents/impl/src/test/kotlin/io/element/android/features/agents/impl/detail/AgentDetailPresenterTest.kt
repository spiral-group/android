/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.agents.impl.detail

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.impl.common.AgentStatus
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.OwnerDmMembership
import io.element.android.libraries.agents.api.OwnerDmReinvite
import io.element.android.libraries.agents.api.OwnerDmReinviteResult
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.BlockedContact
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.agents.test.AN_AGENTS_INSTANT
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.AN_AGENT_USER_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeOwnerDmReinvite
import io.element.android.libraries.agents.test.aNeedsAction
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentDetail
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anAgentRoom
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.anApproval
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.powerlevels.RoomPowerLevels
import io.element.android.libraries.matrix.api.spiral.SpiralAgentGrantException
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.room.defaultRoomPowerLevelValues
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class AgentDetailPresenterTest {
    private val store = FakeAgentsStore()
    private val ownDm = RoomId("!own:spiral.md")
    private val summaries = MutableStateFlow(listOf(aRoomSummary(roomId = RoomId("!named:spiral.md"), name = "Book club")))
    private val client = FakeMatrixClient(roomListService = FakeRoomListService(allRooms = FakeDynamicRoomList(summaries = summaries)))
        .apply { givenFindDmResult(Result.success(ownDm)) }
    private val snackbarDispatcher = SnackbarDispatcher()

    /** What was asked of the room and the platform, in order. */
    private val calls = mutableListOf<String>()

    @Test
    fun `before the read the tab's card draws the page, and the agent, its blocks and what waits are shown`() = runTest {
        val card = anAgentCard(roomCount = 3, isPaused = true)
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(spaces = listOf(anAgentSpace(agents = listOf(card)))))
        createAgentDetailPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.hero?.name).isEqualTo("Ann's assistant")
            assertThat(state.hero?.status).isEqualTo(AgentStatus.Paused)
            assertThat(state.chats).isEqualTo(AgentChatsState.Loading(3))
            assertThat(state.pause).isEqualTo(PauseSwitch(isOn = true, isEnabled = false))
            assertThat(state.waiting).isEqualTo(CountSlot.Loading)
            assertThat(state.blocked).isEqualTo(CountSlot.Loading)
            assertThat(state.showsCalls).isTrue()
            assertThat(store.shown).containsExactly(
                AgentsResource.Agent(AN_AGENT_ID),
                AgentsResource.Blocks(AN_AGENT_ID),
                AgentsResource.NeedsAction,
            )
        }
    }

    @Test
    fun `without a card the page has no hero yet and one placeholder chat`() = runTest {
        createAgentDetailPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.hero).isNull()
            assertThat(state.chats).isEqualTo(AgentChatsState.Loading(1))
        }
    }

    @Test
    fun `the read model names the agent, and its chats are called by the room title rule`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(
            AgentsResource.Agent(AN_AGENT_ID),
            anAgentPage(
                detail = anAgentDetail(displayName = "Olena"),
                rooms = listOf(
                    anAgentRoom(roomId = ownDm, isDm = true, serverName = "Olena and Ann"),
                    anAgentRoom(roomId = RoomId("!named:spiral.md"), serverName = "Server's name"),
                    anAgentRoom(roomId = RoomId("!dm:spiral.md"), isDm = true, serverName = "Olena and Bob"),
                    anAgentRoom(roomId = RoomId("!none:spiral.md"), serverName = null),
                ),
            ),
        )
        createAgentDetailPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.hero?.name).isEqualTo("Olena")
            val titles = (state.chats as AgentChatsState.Rows).rows.map { it.title }
            assertThat(titles).containsExactly(
                AgentRoomTitle.OwnerDm,
                AgentRoomTitle.Name("Book club"),
                AgentRoomTitle.Name("Bob"),
                AgentRoomTitle.NoName,
            ).inOrder()
        }
    }

    @Test
    fun `no chats is empty, a failed read is the failure, and Retry reads the agent again`() = runTest {
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(rooms = emptyList()))
        createAgentDetailPresenter().testOnScreen {
            assertThat(awaitLast().chats).isEqualTo(AgentChatsState.Empty)
            store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Transport))
            val failed = awaitLast()
            assertThat(failed.chats).isEqualTo(AgentChatsState.Failed)
            assertThat(failed.isGone).isFalse()
            failed.eventSink(AgentDetailEvent.Retry)
            testScheduler.advanceUntilIdle()
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
        }
    }

    @Test
    fun `an agent that answers 404 is gone, and the tab reads its spaces again`() = runTest {
        store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.NotFound))
        createAgentDetailPresenter().testOnScreen {
            assertThat(awaitLast().isGone).isTrue()
            assertThat(store.refreshed).contains(AgentsResource.Spaces)
        }
    }

    // Any app can send a link to an agent's page: it would stay nameless, its rows leading to settings nobody can read
    @Test
    fun `an agent that isn't the person's leaves no page, and one that couldn't be read does`() = runTest {
        store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Forbidden))
        createAgentDetailPresenter().testOnScreen {
            assertThat(awaitLast().isGone).isTrue()
            store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Transport))
            assertThat(awaitLast().isGone).isFalse()
        }
    }

    @Test
    fun `calls are the assistant's until a read says it has no voice language`() = runTest {
        createAgentDetailPresenter().testOnScreen {
            assertThat(awaitLast().showsCalls).isTrue()
            store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(voiceLanguage = null)))
            assertThat(awaitLast().showsCalls).isFalse()
            store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(kind = AgentKind.Other)))
            assertThat(awaitLast().showsCalls).isFalse()
        }
    }

    @Test
    fun `waiting counts this agent's cards only, blocked the first page, with a plus when there are more`() = runTest {
        val mine = anApproval()
        val others = anApproval(agentId = AgentId.of("other"))
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction(approvals = listOf(mine, others)))
        store.givenLoaded(AgentsResource.Blocks(AN_AGENT_ID), Paged(persistentListOf(aBlock("a"), aBlock("b")), nextCursor = null))
        createAgentDetailPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.waiting).isEqualTo(CountSlot.Count(1))
            assertThat(state.blocked).isEqualTo(CountSlot.Count(2, isMore = false))
            store.givenLoaded(AgentsResource.Blocks(AN_AGENT_ID), Paged(persistentListOf(aBlock("a")), nextCursor = "next"))
            assertThat(awaitLast().blocked).isEqualTo(CountSlot.Count(1, isMore = true))
            store.givenRead(AgentsResource.NeedsAction, AgentsRead.Failed(AgentsError.Transport))
            assertThat(awaitLast().waiting).isEqualTo(CountSlot.Unknown)
        }
    }

    @Test
    fun `pausing shows at once, writes once, then follows the server after reading the agent and its blocks again`() = runTest {
        val edits = mutableListOf<AgentEdit>()
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        val repository = FakeAgentsRepository(editAgentResult = { _, edit ->
            edits += edit
            AgentsResult.Success(Unit)
        })
        createAgentDetailPresenter(repository).testOnScreen {
            val initial = awaitLast()
            assertThat(initial.pause).isEqualTo(PauseSwitch(isOn = false, isEnabled = true))
            initial.eventSink(AgentDetailEvent.SetPaused(true))
            assertThat(awaitItem().pause).isEqualTo(PauseSwitch(isOn = true, isEnabled = false))
            // A second tap while it is written does nothing
            initial.eventSink(AgentDetailEvent.SetPaused(false))
            testScheduler.advanceUntilIdle()
            // The server's answer is not in the fake store: the switch follows what was read
            assertThat(awaitLast().pause).isEqualTo(PauseSwitch(isOn = false, isEnabled = true))
            assertThat(edits).containsExactly(AgentEdit(isPaused = true))
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID), AgentsResource.Blocks(AN_AGENT_ID))
        }
    }

    @Test
    fun `a pause answered 500 is sent once more, and a resume is not`() = runTest {
        val edits = mutableListOf<AgentEdit>()
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        val repository = FakeAgentsRepository(editAgentResult = { _, edit ->
            edits += edit
            AgentsResult.Failure(AgentsError.Server(500))
        })
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.SetPaused(true))
            testScheduler.advanceUntilIdle()
            assertThat(edits).containsExactly(AgentEdit(isPaused = true), AgentEdit(isPaused = true))
            assertThat(awaitLast().snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_agent_edit_failure)
            edits.clear()
            awaitLast().eventSink(AgentDetailEvent.SetPaused(false))
            testScheduler.advanceUntilIdle()
            assertThat(edits).containsExactly(AgentEdit(isPaused = false))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a pause outlives the page left before the server answered, its one repeat too`() = runTest {
        val edits = mutableListOf<AgentEdit>()
        val gate = CompletableDeferred<Unit>()
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        val repository = object : AgentsRepository by FakeAgentsRepository() {
            override suspend fun editAgent(id: AgentId, edit: AgentEdit): AgentsResult<Unit> {
                edits += edit
                gate.await()
                return AgentsResult.Failure(AgentsError.Server(500))
            }
        }
        // The server answers after the page is gone
        launch {
            delay(10_000)
            gate.complete(Unit)
        }
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.SetPaused(true))
            awaitLast()
        }
        advanceTimeBy(20_000)
        runCurrent()
        assertThat(edits).containsExactly(AgentEdit(isPaused = true), AgentEdit(isPaused = true))
        assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID), AgentsResource.Blocks(AN_AGENT_ID))
    }

    @Test
    fun `a page opened again while its pause is written shows it on its way, and sends no second write`() = runTest {
        val edits = mutableListOf<AgentEdit>()
        val gate = CompletableDeferred<Unit>()
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        val repository = object : AgentsRepository by FakeAgentsRepository() {
            override suspend fun editAgent(id: AgentId, edit: AgentEdit): AgentsResult<Unit> {
                edits += edit
                gate.await()
                return AgentsResult.Success(Unit)
            }
        }
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.SetPaused(true))
            awaitLast()
        }
        // Back, and the page again at once
        createAgentDetailPresenter(repository).testOnScreen {
            val reopened = awaitLast()
            assertThat(reopened.pause).isEqualTo(PauseSwitch(isOn = true, isEnabled = false))
            reopened.eventSink(AgentDetailEvent.SetPaused(false))
            awaitLast()
            gate.complete(Unit)
            assertThat(awaitLast().pause.isEnabled).isTrue()
        }
        assertThat(edits).containsExactly(AgentEdit(isPaused = true))
    }

    @Test
    fun `the switch takes no tap before the agent is read`() = runTest {
        val repository = FakeAgentsRepository()
        createAgentDetailPresenter(repository).testOnScreen {
            val state = awaitLast()
            assertThat(state.pause.isEnabled).isFalse()
            state.eventSink(AgentDetailEvent.SetPaused(true))
            testScheduler.advanceUntilIdle()
            // The fake's default would throw on a write
            assertThat(store.reread).isEmpty()
        }
    }

    @Test
    fun `Message opens the person's chat with the agent`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        createAgentDetailPresenter().testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            awaitLast()
            assertThat(navigator.openedRooms).containsExactly(ownDm)
        }
    }

    @Test
    fun `Message with the agent's invite still pending opens the invite and creates nothing`() = runTest {
        client.givenFindDmResult(Result.success(null))
        val invite = RoomId("!invite:spiral.md")
        summaries.value = listOf(aPendingInviteFromTheAgent(invite))
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        createAgentDetailPresenter().testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            awaitLast()
            assertThat(navigator.openedRooms).containsExactly(invite)
        }
    }

    @Test
    fun `Message without a chat has the platform invite the person back, and opens the room it answers`() = runTest {
        client.givenFindDmResult(Result.success(null))
        val answer = CompletableDeferred<OwnerDmReinviteResult>()
        val reinvite = FakeOwnerDmReinvite(result = { answer.await() })
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            assertThat(awaitLast().isOpeningChat).isTrue()
            assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
            assertThat(navigator.openedRooms).isEmpty()
            // A second tap while it waits asks nothing more
            awaitLast().eventSink(AgentDetailEvent.Message)
            awaitLast()
            assertThat(reinvite.asked).hasSize(1)
            answer.complete(OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited))
            assertThat(awaitLast().isOpeningChat).isFalse()
            assertThat(navigator.openedRooms).containsExactly(repaired)
        }
    }

    @Test
    fun `while a read says the person can't be reached, Message asks the platform though another chat with the agent is on the device`() =
        runTest {
            // A chat with the agent the person is in, and its invite pending: neither is the one the agent can reach them in
            client.givenFindDmResult(Result.success(ownDm))
            summaries.value = listOf(aPendingInviteFromTheAgent())
            val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited) })
            store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
            store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(isOwnerDmReachable = false)))
            createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
                awaitLast().eventSink(AgentDetailEvent.Message)
                awaitLast()
                assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
                assertThat(navigator.openedRooms).containsExactly(repaired)
            }
        }

    @Test
    fun `once a read says the person can be reached, Message opens the chat on the device and asks the platform nothing`() = runTest {
        val reinvite = FakeOwnerDmReinvite()
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(isOwnerDmReachable = true)))
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            awaitLast()
            assertThat(reinvite.asked).isEmpty()
            assertThat(navigator.openedRooms).containsExactly(ownDm)
        }
    }

    @Test
    fun `after a re-invite the page reads reachable, and Message opens the invite not accepted yet before another chat`() = runTest {
        // Another chat with the agent the person is in, and the owner DM's invite they backed out of
        client.givenFindDmResult(Result.success(ownDm))
        summaries.value = listOf(aPendingInviteFromTheAgent(repaired))
        val reinvite = FakeOwnerDmReinvite()
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(isOwnerDmReachable = true)))
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            awaitLast()
            assertThat(navigator.openedRooms).containsExactly(repaired)
            assertThat(reinvite.asked).isEmpty()
        }
    }

    @Test
    fun `while the page names the reachable owner DM, Message opens it, never another chat with the agent`() = runTest {
        // Another chat with the agent the person is in, and another invite from it: neither is the owner DM the platform names
        val named = RoomId("!owner-dm:spiral.md")
        for (membership in listOf(CurrentUserMembership.JOINED, CurrentUserMembership.INVITED)) {
            client.givenFindDmResult(Result.success(ownDm))
            summaries.value = listOf(aPendingInviteFromTheAgent(), aRoomOnTheDevice(named, membership))
            val reinvite = FakeOwnerDmReinvite()
            store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
            store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(ownerDmRoomId = named)))
            navigator.openedRooms.clear()
            createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
                awaitLast().eventSink(AgentDetailEvent.Message)
                awaitLast()
                assertThat(navigator.openedRooms).containsExactly(named)
                assertThat(reinvite.asked).isEmpty()
            }
        }
    }

    @Test
    fun `the owner DM the page names, not on the device yet, is waited for up to 3 seconds and opens when it comes`() = runTest {
        val named = RoomId("!owner-dm:spiral.md")
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(ownerDmRoomId = named)))
        createAgentDetailPresenter().testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            advanceTimeBy(2.seconds)
            assertThat(navigator.openedRooms).isEmpty()
            summaries.value += aRoomOnTheDevice(named, CurrentUserMembership.INVITED)
            awaitLast()
            assertThat(navigator.openedRooms).containsExactly(named)
        }
    }

    @Test
    fun `an owner DM the page names that doesn't come in 3 seconds is given back by the platform, never another chat`() = runTest {
        val named = RoomId("!owner-dm:spiral.md")
        summaries.value = listOf(aPendingInviteFromTheAgent())
        val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited) })
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(ownerDmRoomId = named)))
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            advanceTimeBy(2.9.seconds)
            assertThat(reinvite.asked).isEmpty()
            advanceTimeBy(0.2.seconds)
            awaitLast()
            // As iOS lane P (76570dc35): no other chat with the agent opens while its room is known
            assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
            assertThat(navigator.openedRooms).containsExactly(repaired)
        }
    }

    @Test
    fun `a re-invite gets its share of Message's deadline to wait for its room, so one that succeeds late opens it`() = runTest {
        val named = RoomId("!owner-dm:spiral.md")
        val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited) })
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(ownerDmRoomId = named)))
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            advanceTimeBy(3.1.seconds)
            awaitLast()
            // 3 s of 15 went to the named room: half of the 12 left
            assertThat(reinvite.roomWaits).containsExactly(6.seconds)
            assertThat(navigator.openedRooms).containsExactly(repaired)
        }
    }

    @Test
    fun `an owner DM the page names that the person left isn't opened nor waited for, and the platform is asked`() = runTest {
        val named = RoomId("!owner-dm:spiral.md")
        // The room list leaves out rooms the person left: the room's own membership says it
        summaries.value = listOf(aPendingInviteFromTheAgent())
        client.getRoomInfoLambda = { Result.success(aRoomOnTheDevice(named, CurrentUserMembership.LEFT).info) }
        val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited) })
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(ownerDmRoomId = named)))
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            // Well within the 3 s the named room would be waited for
            awaitLast()
            assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
            assertThat(navigator.openedRooms).containsExactly(repaired)
        }
    }

    @Test
    fun `a room the page names that is a group isn't opened, and what the device holds opens`() = runTest {
        val named = RoomId("!owner-dm:spiral.md")
        val group = aRoomSummary(info = aRoomInfo(id = named, isDirect = false, currentUserMembership = CurrentUserMembership.JOINED))
        summaries.value = listOf(aPendingInviteFromTheAgent(), group)
        val reinvite = FakeOwnerDmReinvite()
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(ownerDmRoomId = named)))
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            awaitLast()
            assertThat(navigator.openedRooms).containsExactly(RoomId("!invite:spiral.md"))
            assertThat(reinvite.asked).isEmpty()
        }
    }

    @Test
    fun `a second Message tap while the owner DM is waited for is dropped`() = runTest {
        val named = RoomId("!owner-dm:spiral.md")
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(ownerDmRoomId = named)))
        createAgentDetailPresenter().testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            advanceTimeBy(1.seconds)
            assertThat(awaitLast().isOpeningChat).isTrue()
            awaitLast().eventSink(AgentDetailEvent.Message)
            advanceTimeBy(0.5.seconds)
            summaries.value += aRoomOnTheDevice(named, CurrentUserMembership.JOINED)
            awaitLast()
            assertThat(navigator.openedRooms).containsExactly(named)
            assertThat(awaitLast().isOpeningChat).isFalse()
        }
    }

    @Test
    fun `Message has one 15 second deadline with the re-invite, then says the chat couldn't open`() = runTest {
        val named = RoomId("!owner-dm:spiral.md")
        val reinvite = FakeOwnerDmReinvite(result = { awaitCancellation() })
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(ownerDmRoomId = named)))
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            // The named room is waited for 3 s, then the platform is asked, and nothing answers
            advanceTimeBy(14.5.seconds)
            assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
            assertThat(awaitLast().isOpeningChat).isTrue()
            advanceTimeBy(1.seconds)
            val state = awaitLast()
            assertThat(state.isOpeningChat).isFalse()
            assertThat(state.snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_feed_author_chat_failed)
        }
        assertThat(navigator.openedRooms).isEmpty()
    }

    @Test
    fun `while a read says the person can't be reached, the owner DM the page names isn't opened and the platform is asked`() = runTest {
        val named = RoomId("!owner-dm:spiral.md")
        summaries.value = listOf(aRoomOnTheDevice(named, CurrentUserMembership.JOINED))
        val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited) })
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        store.givenLoaded(
            AgentsResource.Agent(AN_AGENT_ID),
            anAgentPage(detail = anAgentDetail(isOwnerDmReachable = false, ownerDmRoomId = named)),
        )
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            awaitLast()
            assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
            assertThat(navigator.openedRooms).containsExactly(repaired)
        }
    }

    @Test
    fun `a chat that couldn't be looked for on the device is given back by the platform`() = runTest {
        client.givenFindDmResult(Result.failure(IllegalStateException("no sync")))
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        createAgentDetailPresenter(reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited) })).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            awaitLast()
            assertThat(navigator.openedRooms).containsExactly(repaired)
        }
    }

    @Test
    fun `a page left while the platform is asked opens nothing afterwards`() = runTest {
        client.givenFindDmResult(Result.success(null))
        val answer = CompletableDeferred<OwnerDmReinviteResult>()
        val asked = CompletableDeferred<Unit>()
        val reinvite = FakeOwnerDmReinvite(
            result = {
                asked.complete(Unit)
                answer.await()
            },
        )
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        createAgentDetailPresenter(reinvite = reinvite).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            asked.await()
            cancelAndIgnoreRemainingEvents()
        }
        answer.complete(OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited))
        advanceTimeBy(11.seconds)
        assertThat(navigator.openedRooms).isEmpty()
    }

    @Test
    fun `an invite back that failed opens nothing, makes no chat, and says why`() = runTest {
        client.givenFindDmResult(Result.success(null))
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        val failed = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_rate_limited, canRetry = false) })
        createAgentDetailPresenter(reinvite = failed).testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.Message)
            val state = awaitLast()
            assertThat(state.snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_feed_author_chat_rate_limited)
            assertThat(state.isOpeningChat).isFalse()
        }
        assertThat(navigator.openedRooms).isEmpty()
    }

    @Test
    fun `the banner shows only when a read says the person left their chat with it`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
        createAgentDetailPresenter().testOnScreen {
            // Loading: no banner on a guess
            assertThat(awaitLast().isOwnerDmUnreachable).isFalse()
            store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(isOwnerDmReachable = false)))
            assertThat(awaitLast().isOwnerDmUnreachable).isTrue()
            store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Transport))
            assertThat(awaitLast().isOwnerDmUnreachable).isFalse()
            store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(isOwnerDmReachable = true)))
            assertThat(awaitLast().isOwnerDmUnreachable).isFalse()
        }
    }

    @Test
    fun `no chat to add the agent to says so instead of an empty picker`() = runTest {
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(rooms = listOf(anAgentRoom(roomId = RoomId("!group:spiral.md")))))
        summaries.value = listOf(
            // A chat of two
            aRoomSummary(info = aRoomInfo(id = RoomId("!two:spiral.md"), isDirect = true, activeMembersCount = 2)),
            // It is there already, in a group the person may invite into: nothing to pick, and no «may not invite» line
            aGroupOnTheDevice(RoomId("!group:spiral.md"), canOwnUserInvite = true),
        )
        createAgentDetailPresenter().testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.AddToChat)
            val state = awaitLast()
            assertThat(state.addToChat).isEqualTo(AddToChatState.NothingToPick)
            assertThat(navigator.pickers).isEmpty()
            state.eventSink(AgentDetailEvent.ClearAddToChat)
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.Idle)
        }
    }

    @Test
    fun `groups none of which lets the person invite say why instead of an empty picker`() = runTest {
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(rooms = emptyList()))
        summaries.value = listOf(
            aGroupOnTheDevice(RoomId("!closed:spiral.md"), canOwnUserInvite = false),
            // Power levels not in the store yet: not offered either
            aRoomSummary(info = aRoomInfo(id = RoomId("!unknown:spiral.md"), activeMembersCount = 4, roomPowerLevels = null)),
        )
        createAgentDetailPresenter().testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.AddToChat)
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.NoneMayInvite)
            assertThat(navigator.pickers).isEmpty()
        }
    }

    @Test
    fun `the picker leaves out the chats the agent is in`() = runTest {
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(rooms = listOf(anAgentRoom(roomId = RoomId("!group:spiral.md")))))
        summaries.value = listOf(aGroupOnTheDevice(RoomId("!other:spiral.md"), canOwnUserInvite = true))
        createAgentDetailPresenter().testOnScreen {
            awaitLast().eventSink(AgentDetailEvent.AddToChat)
            awaitLast()
            assertThat(navigator.pickers).containsExactly(
                RoomSelectFilter.AddAgent(AN_AGENT_USER_ID, excludedRoomIds = setOf(RoomId("!group:spiral.md")))
            )
        }
    }

    @Test
    fun `adding invites the agent as the person, then has it join, and reads the agent and the spaces again`() = runTest {
        val room = givenGroup(inviteResult = Result.success(Unit))
        val repository = FakeAgentsRepository(joinRoomResult = { agentId, roomId ->
            calls += "join ${agentId.value} ${roomId.value}"
            AgentsResult.Success(Unit)
        })
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast()
            pickedRooms.send(room)
            val state = awaitLast()
            // The person invites the agent first, then the platform has it accept
            assertThat(calls).containsExactly("invite ${AN_AGENT_USER_ID.value}", "join ${AN_AGENT_ID.value} ${room.value}").inOrder()
            assertThat(state.addToChat).isEqualTo(AddToChatState.Idle)
            assertThat(state.snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_agent_detail_added_to_chat)
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID), AgentsResource.Spaces)
        }
    }

    @Test
    fun `an invite that failed stops before the join, so an agent never joins without its grant`() = runTest {
        // The grant comes first in the room's invite: a grant that throws sends no invite either
        val room = givenGroup(inviteResult = Result.failure(IllegalStateException("grant refused")))
        val repository = FakeAgentsRepository(joinRoomResult = { agentId, roomId ->
            calls += "join ${agentId.value} ${roomId.value}"
            AgentsResult.Success(Unit)
        })
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast()
            pickedRooms.send(room)
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.Failed)
            assertThat(calls).containsExactly("invite ${AN_AGENT_USER_ID.value}")
        }
    }

    @Test
    fun `a grant that failed stops before the join, also for an agent invited before`() = runTest {
        val room = givenGroup(
            inviteResult = Result.failure(SpiralAgentGrantException(IllegalStateException("offline"))),
            member = RoomMembershipState.INVITE,
        )
        val repository = FakeAgentsRepository(joinRoomResult = { agentId, roomId ->
            calls += "join ${agentId.value} ${roomId.value}"
            AgentsResult.Success(Unit)
        })
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast()
            pickedRooms.send(room)
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.Failed)
            assertThat(calls).containsExactly("invite ${AN_AGENT_USER_ID.value}")
        }
    }

    @Test
    fun `an invite that failed for an agent invited before still has it join, and isn't withdrawn when the join fails`() = runTest {
        val kicks = mutableListOf<UserId>()
        val room = givenGroup(inviteResult = Result.failure(IllegalStateException()), member = RoomMembershipState.INVITE, kicks = kicks)
        val repository = FakeAgentsRepository(joinRoomResult = { _, _ -> AgentsResult.Failure(AgentsError.Transport) })
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast()
            pickedRooms.send(room)
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.Failed)
            assertThat(kicks).isEmpty()
        }
    }

    @Test
    fun `a re-invite that succeeds for an agent invited before isn't withdrawn when the join fails`() = runTest {
        val kicks = mutableListOf<UserId>()
        // A member invited the agent before this attempt: that invite isn't this attempt's to take back
        val room = givenGroup(inviteResult = Result.success(Unit), member = RoomMembershipState.INVITE, kicks = kicks)
        val repository = FakeAgentsRepository(joinRoomResult = { _, _ -> AgentsResult.Failure(AgentsError.Server(502)) })
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast()
            pickedRooms.send(room)
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.Failed)
            assertThat(kicks).isEmpty()
        }
    }

    @Test
    fun `a join that fails withdraws the invite this sent`() = runTest {
        val kicks = mutableListOf<UserId>()
        val room = givenGroup(inviteResult = Result.success(Unit), kicks = kicks)
        val repository = FakeAgentsRepository(joinRoomResult = { _, _ -> AgentsResult.Failure(AgentsError.Server(502)) })
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast()
            pickedRooms.send(room)
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.Failed)
            assertThat(kicks).containsExactly(AN_AGENT_USER_ID)
        }
    }

    @Test
    fun `a join that failed but landed meanwhile keeps the agent in the chat`() = runTest {
        val kicks = mutableListOf<UserId>()
        // The platform had the agent accept, and its answer was lost
        val room = givenGroup(inviteResult = Result.success(Unit), afterInvite = RoomMembershipState.JOIN, kicks = kicks)
        val repository = FakeAgentsRepository(joinRoomResult = { _, _ -> AgentsResult.Failure(AgentsError.Transport) })
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createAgentDetailPresenter(repository).testOnScreen {
            awaitLast()
            pickedRooms.send(room)
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.Failed)
            assertThat(kicks).isEmpty()
        }
    }

    @Test
    fun `an agent in the chat already is said so, and a room not joined fails`() = runTest {
        val room = givenGroup(member = RoomMembershipState.JOIN)
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createAgentDetailPresenter().testOnScreen {
            awaitLast()
            pickedRooms.send(room)
            val state = awaitLast()
            assertThat(state.addToChat).isEqualTo(AddToChatState.AlreadyInChat)
            state.eventSink(AgentDetailEvent.ClearAddToChat)
            pickedRooms.send(RoomId("!notjoined:spiral.md"))
            assertThat(awaitLast().addToChat).isEqualTo(AddToChatState.Failed)
        }
    }

    private fun givenGroup(
        inviteResult: Result<Unit> = Result.success(Unit),
        member: RoomMembershipState = RoomMembershipState.LEAVE,
        afterInvite: RoomMembershipState = RoomMembershipState.INVITE,
        kicks: MutableList<UserId> = mutableListOf(),
    ): RoomId {
        val roomId = RoomId("!group:spiral.md")
        var isInvited = false
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomId = roomId,
                getUpdatedMemberResult = { Result.success(aRoomMember(userId = it, membership = if (isInvited) afterInvite else member)) },
            ),
            inviteUserResult = { userId ->
                calls += "invite ${userId.value}"
                isInvited = inviteResult.isSuccess
                inviteResult
            },
            kickUserResult = { userId, _ ->
                kicks += userId
                Result.success(Unit)
            },
        )
        client.givenGetRoomResult(roomId, room)
        return roomId
    }

    private fun aBlock(id: String) = BlockedContact(contactId = "@$id:spiral.md", displayName = null, blockedAt = AN_AGENTS_INSTANT)

    private suspend fun AgentDetailPresenter.testOnScreen(block: suspend TurbineTestContext<AgentDetailState>.() -> Unit) =
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED), block)

    private var last: AgentDetailState? = null

    /** The state once what was given has been taken up: the presenter's effects run on the test's clock. */
    private suspend fun TurbineTestContext<AgentDetailState>.awaitLast(): AgentDetailState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }

    private val repaired = RoomId("!repaired:spiral.md")

    private fun aGroupOnTheDevice(roomId: RoomId, canOwnUserInvite: Boolean) = aRoomSummary(
        info = aRoomInfo(
            id = roomId,
            activeMembersCount = 3,
            roomPowerLevels = RoomPowerLevels(defaultRoomPowerLevelValues(), persistentMapOf(), canOwnUserInvite),
        ),
    )

    private fun aRoomOnTheDevice(roomId: RoomId, membership: CurrentUserMembership) = aRoomSummary(
        info = aRoomInfo(id = roomId, isDirect = true, currentUserMembership = membership, inviter = aRoomMember(userId = AN_AGENT_USER_ID)),
    )

    private fun aPendingInviteFromTheAgent(roomId: RoomId = RoomId("!invite:spiral.md")) = aRoomSummary(
        info = aRoomInfo(
            id = roomId,
            isDirect = true,
            currentUserMembership = CurrentUserMembership.INVITED,
            inviter = aRoomMember(userId = AN_AGENT_USER_ID),
        )
    )

    private val navigator = RecordingNavigator()
    private val pickedRooms = Channel<RoomId>(Channel.UNLIMITED)

    private class RecordingNavigator : AgentDetailNavigator {
        val openedRooms = mutableListOf<RoomId>()
        val pickers = mutableListOf<RoomSelectFilter.AddAgent>()

        override fun openRoom(roomId: RoomId) {
            openedRooms += roomId
        }

        override fun openAddToChatPicker(filter: RoomSelectFilter.AddAgent) {
            pickers += filter
        }
    }

    /** The session's own, so it outlives a page: one per test, made with its first page. */
    private var pauseWriter: AgentPauseWriter? = null

    private fun TestScope.createAgentDetailPresenter(
        repository: AgentsRepository = FakeAgentsRepository(),
        reinvite: OwnerDmReinvite = FakeOwnerDmReinvite(),
    ) = AgentDetailPresenter(
        agentId = AN_AGENT_ID,
        navigator = navigator,
        pickedRooms = pickedRooms.receiveAsFlow(),
        store = store,
        addAgentToChat = AddAgentToChat(client, repository, store, snackbarDispatcher),
        matrixClient = client,
        snackbarDispatcher = snackbarDispatcher,
        pauseWriter = pauseWriter ?: AgentPauseWriter(repository, store, snackbarDispatcher, sessionCoroutineScope = this).also { pauseWriter = it },
        ownerDmReinvite = reinvite,
        timeSource = testTimeSource,
    )
}
