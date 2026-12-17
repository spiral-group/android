/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.addagent

import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.impl.ANOTHER_AGENT
import io.element.android.features.roomtools.impl.ANOTHER_AGENT_USER
import io.element.android.features.roomtools.impl.AN_AGENT
import io.element.android.features.roomtools.impl.AN_AGENT_USER
import io.element.android.features.roomtools.impl.OnScreen
import io.element.android.features.roomtools.impl.aRead
import io.element.android.features.roomtools.impl.anAgent
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.api.model.AgentSpace
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomMember
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AddAgentPresenterTest {
    private val store = FakeAgentsStore()
    private val invites = mutableListOf<UserId>()
    private val joins = mutableListOf<String>()
    private var inviteResult: Result<Unit> = Result.success(Unit)
    private val room = FakeJoinedRoom(
        // ADR-0017: nobody is joined from here; a join of this room would be recorded
        baseRoom = FakeBaseRoom(roomId = A_ROOM_ID, joinRoomResult = {
            joins += "room"
            Result.success(Unit)
        }),
        inviteUserResult = {
            invites += it
            inviteResult
        },
    )
    private val invited = mutableListOf<AgentId>()
    private val onScreen = OnScreen<AddAgentState>()
    private val tools = AgentsResource.RoomTools(A_ROOM_ID)

    private fun spaces(failed: Set<String> = emptySet(), vararg spaces: AgentSpace) =
        AgentSpaces(spaces.toList().toImmutableList(), isProvisioning = false, failedSpaceIds = failed.toImmutableSet())

    private val personal = AgentSpace(
        id = "p",
        isPersonal = true,
        name = "Personal",
        agents = persistentListOf(
            anAgentCard(id = AN_AGENT, userId = AN_AGENT_USER, displayName = "Nova"),
            anAgentCard(id = ANOTHER_AGENT, userId = ANOTHER_AGENT_USER, displayName = "Juno"),
            anAgentCard(id = AgentId.of("old"), userId = UserId("@agent-old:matrix.org"), displayName = "Old", lifecycle = AgentLifecycle.Archived),
        ),
    )

    @Test
    fun `no invite goes out before this opening's member read and a room read have answered`() = runTest {
        room.baseRoom.givenUpdateMembersResult { }
        store.givenLoaded(AgentsResource.Spaces, spaces(spaces = arrayOf(personal)))
        onScreen.test(presenter()) { screen ->
            val waiting = screen.awaitLast(this)
            // The member read answered; the room read hasn't
            assertThat(waiting.canInvite).isFalse()
            waiting.eventSink(AddAgentEvent.Invite(ANOTHER_AGENT))
            screen.awaitLast(this)
            assertThat(invites).isEmpty()
            // A failed room read is an answer too: the members say who is in
            store.givenRead(tools, AgentsRead.Failed(AgentsError.Server(500)))
            assertThat(screen.awaitLast(this).canInvite).isTrue()
        }
    }

    @Test
    fun `a space with agents that couldn't be read fails the page, never a shorter list`() = runTest {
        room.baseRoom.givenUpdateMembersResult { }
        val company = AgentSpace(id = "c", isPersonal = false, name = "Acme", agents = null)
        store.givenLoaded(AgentsResource.Spaces, spaces(setOf("c"), personal, company))
        onScreen.test(presenter()) { screen ->
            assertThat(screen.awaitLast(this).content).isEqualTo(AddAgentContent.Failed)
        }
    }

    @Test
    fun `an agent that is invited, joined, or in the room read is in this chat, and no archived one is listed`() = runTest {
        room.baseRoom.givenUpdateMembersResult { }
        room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(AN_AGENT_USER, membership = RoomMembershipState.INVITE))))
        store.givenLoaded(AgentsResource.Spaces, spaces(spaces = arrayOf(personal)))
        store.givenLoaded(tools, aRead(anAgent(ANOTHER_AGENT, ANOTHER_AGENT_USER.value)))
        onScreen.test(presenter()) { screen ->
            val state = screen.awaitLast(this)
            val rows = (state.content as AddAgentContent.Loaded).sections.single().rows
            assertThat(rows.map { it.name to it.isInChat }).containsExactly("Nova" to true, "Juno" to true).inOrder()
            state.eventSink(AddAgentEvent.Invite(AN_AGENT))
            screen.awaitLast(this)
            assertThat(invites).isEmpty()
        }
    }

    @Test
    fun `a tap invites the agent and only invites, then the kinds of that agent follow`() = runTest {
        room.baseRoom.givenUpdateMembersResult { }
        store.givenLoaded(AgentsResource.Spaces, spaces(spaces = arrayOf(personal)))
        store.givenLoaded(tools, aRead())
        onScreen.test(presenter()) { screen ->
            screen.awaitLast(this).eventSink(AddAgentEvent.Invite(ANOTHER_AGENT))
            screen.awaitLast(this)
            assertThat(invites).containsExactly(ANOTHER_AGENT_USER)
            assertThat(invited).containsExactly(ANOTHER_AGENT)
            assertThat(store.reread).contains(tools)
            assertThat(joins).isEmpty()
        }
    }

    @Test
    fun `an invite that failed, as when the grant's request failed, says so and goes nowhere`() = runTest {
        room.baseRoom.givenUpdateMembersResult { }
        inviteResult = Result.failure(IllegalStateException("grant failed"))
        store.givenLoaded(AgentsResource.Spaces, spaces(spaces = arrayOf(personal)))
        store.givenLoaded(tools, aRead())
        onScreen.test(presenter()) { screen ->
            screen.awaitLast(this).eventSink(AddAgentEvent.Invite(ANOTHER_AGENT))
            val state = screen.awaitLast(this)
            assertThat(state.hasFailed).isTrue()
            assertThat(state.invitingAgentId).isNull()
            assertThat(invited).isEmpty()
        }
    }

    @Test
    fun `a double tap sends one invite`() = runTest {
        room.baseRoom.givenUpdateMembersResult { }
        store.givenLoaded(AgentsResource.Spaces, spaces(spaces = arrayOf(personal)))
        store.givenLoaded(tools, aRead())
        onScreen.test(presenter()) { screen ->
            val state = screen.awaitLast(this)
            state.eventSink(AddAgentEvent.Invite(ANOTHER_AGENT))
            state.eventSink(AddAgentEvent.Invite(ANOTHER_AGENT))
            screen.awaitLast(this)
            assertThat(invites).containsExactly(ANOTHER_AGENT_USER)
        }
    }

    private fun presenter() = AddAgentPresenter({ invited += it }, room, store)
}
