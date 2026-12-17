/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.agent

import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.features.roomtools.api.ToolEdit
import io.element.android.features.roomtools.impl.AN_AGENT
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.androidutils.toast.FakeToastHelper
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** G3: the agent's page opens its tools on any chat its agent is in; the person's copy of the room is used only while they are in it. */
class AgentToolsRoomTest {
    private val server = A_SESSION_ID.value.substringAfter(':')
    private val nova = UserId("@assistant-nova:$server")
    private val store = FakeAgentsStore()

    @Test
    fun `in a chat the person is in, members can be picked and the room's agents go to the store until the screens go`() = runTest {
        val room = FakeBaseRoom(roomId = A_ROOM_ID).apply {
            givenUpdateMembersResult {}
            givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(nova))))
        }
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }
        val agentRoom = AgentToolsRoom(client, A_ROOM_ID)
        val run = backgroundScope.launch { agentRoom.run(store) }
        runCurrent()

        assertThat(agentRoom.canPickMembers()).isTrue()
        assertThat(agentRoom.toolsRoom.joined.value).isSameInstanceAs(room)
        assertThat(agentRoom.toolsRoom.members.first()).isInstanceOf(RoomMembersState.Ready::class.java)
        // A join seen here cuts a catalog's 503 wait short, as in the chat's own tools (lane A)
        assertThat(store.roomAgents).containsExactly(A_ROOM_ID to setOf(nova))

        run.cancel()
        runCurrent()
        assertThat(store.roomAgents.last()).isEqualTo(A_ROOM_ID to null)
        room.assertDestroyed()
    }

    @Test
    fun `a chat this device doesn't know, a visitor's DM, has no members to pick and names nobody`() = runTest {
        val agentRoom = AgentToolsRoom(FakeMatrixClient(), RoomId("!visitor:elsewhere.org"))
        val picks = async { agentRoom.canPickMembers() }
        backgroundScope.launch { agentRoom.run(store) }
        runCurrent()

        assertThat(picks.await()).isFalse()
        assertThat(agentRoom.toolsRoom.joined.value).isNull()
        assertThat(agentRoom.toolsRoom.members.first()).isEqualTo(RoomMembersState.Unknown)
        assertThat(store.roomAgents).isEmpty()
    }

    @Test
    fun `People opens the picker in a chat the person is in, and anywhere else says where to pick them`() = runTest {
        val room = FakeBaseRoom(roomId = A_ROOM_ID).apply { givenUpdateMembersResult {} }
        val inChat = AgentToolsRoom(FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }, A_ROOM_ID)
        val visitors = AgentToolsRoom(FakeMatrixClient(), RoomId("!visitor:elsewhere.org"))
        listOf(inChat, visitors).forEach { backgroundScope.launch { it.run(store) } }
        runCurrent()
        val toasts = FakeToastHelper()
        val opened = mutableListOf<String>()

        inChat.openMembers(toasts) { opened += "in chat" }
        visitors.openMembers(toasts) { opened += "visitor's" }

        assertThat(opened).containsExactly("in chat")
        assertThat(toasts.shownToasts).containsExactly(SpiralStrings.screen_agent_in_room_member_picker_unavailable)
    }

    @Test
    fun `a chat the person left is one they aren't in, and its room goes at once`() = runTest {
        val room = FakeBaseRoom(roomId = A_ROOM_ID, initialRoomInfo = aRoomInfo(currentUserMembership = CurrentUserMembership.LEFT))
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }
        val agentRoom = AgentToolsRoom(client, A_ROOM_ID)
        backgroundScope.launch { agentRoom.run(store) }
        runCurrent()

        assertThat(agentRoom.canPickMembers()).isFalse()
        assertThat(agentRoom.toolsRoom.joined.value).isNull()
        room.assertDestroyed()
    }

    @Test
    fun `Add a tool opens the kinds, an edit its form, and call translation, which has none in this version, the kinds`() {
        assertThat(AgentToolsTarget(AN_AGENT, A_ROOM_ID, edit = null).toNavTarget()).isEqualTo(AgentToolsFlowNode.NavTarget.Kinds)
        assertThat(AgentToolsTarget(AN_AGENT, A_ROOM_ID, ToolEdit(RoomToolKind.Simplify, "t1")).toNavTarget())
            .isEqualTo(AgentToolsFlowNode.NavTarget.Form(RoomToolKind.Simplify, "t1"))
        assertThat(AgentToolsTarget(AN_AGENT, A_ROOM_ID, ToolEdit(RoomToolKind.LiveTranslate, "t2")).toNavTarget())
            .isEqualTo(AgentToolsFlowNode.NavTarget.Kinds)
    }
}
