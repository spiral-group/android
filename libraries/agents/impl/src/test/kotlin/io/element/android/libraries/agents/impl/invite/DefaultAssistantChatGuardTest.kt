/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.invite

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultAssistantChatGuardTest {
    private val assistant = UserId("@assistant-x:other.org")
    private val roomId = RoomId("!chat:spiral.md")

    @Test
    fun `the own personal assistant's chat isn't left, nor one whose owner can't be told`() = runTest {
        val cases = listOf(
            AgentOwnership.Own(anAgentCard(userId = assistant)) to false,
            AgentOwnership.Unknown(isReading = true) to false,
            AgentOwnership.Unknown(isReading = false) to false,
            AgentOwnership.Own(anAgentCard(userId = assistant, kind = AgentKind.Other)) to true,
            AgentOwnership.SomeoneElses to true,
        )
        for ((ownership, allowed) in cases) {
            val store = FakeAgentsStore()
            store.givenOwnership(assistant, ownership)
            val guard = DefaultAssistantChatGuard(aClient(aDm(other = assistant)), store)
            assertThat(guard.allowsLeave(roomId)).isEqualTo(allowed)
            // Read anew, and shown only while it is asked
            assertThat(store.reread).containsExactly(AgentsResource.Spaces)
            assertThat(store.shown).isEmpty()
        }
    }

    @Test
    fun `the store's answer after the reread counts`() = runTest {
        lateinit var store: FakeAgentsStore
        store = FakeAgentsStore(rereadResult = { store.givenOwnership(assistant, AgentOwnership.Own(anAgentCard(userId = assistant))) })
        store.givenOwnership(assistant, AgentOwnership.SomeoneElses)
        assertThat(DefaultAssistantChatGuard(aClient(aDm(other = assistant)), store).allowsLeave(roomId)).isFalse()
    }

    @Test
    fun `a person's chat and a group are left, nothing is read for them`() = runTest {
        val store = FakeAgentsStore()
        assertThat(DefaultAssistantChatGuard(aClient(aDm(other = UserId("@bob:spiral.md"))), store).allowsLeave(roomId)).isTrue()
        val group = FakeBaseRoom(
            roomId = roomId,
            initialRoomInfo = aRoomInfo(id = roomId, isDm = false, heroes = listOf(MatrixUser(assistant), MatrixUser(UserId("@bob:spiral.md")))),
        )
        assertThat(DefaultAssistantChatGuard(aClient(group), store).allowsLeave(roomId)).isTrue()
        assertThat(store.reread).isEmpty()
    }

    @Test
    fun `a room with only an assistant in it, not marked as direct, is one with that assistant`() = runTest {
        val store = FakeAgentsStore()
        val room = FakeBaseRoom(roomId = roomId, initialRoomInfo = aRoomInfo(id = roomId, isDm = false, heroes = listOf(MatrixUser(assistant))))
        assertThat(DefaultAssistantChatGuard(aClient(room), store).allowsLeave(roomId)).isFalse()
    }

    @Test
    fun `a chat with a name of its own and no heroes is told by its count, and its members only when it has two`() = runTest {
        fun aNamedRoom(count: Long, members: Result<List<RoomMember>>? = null) = FakeBaseRoom(
            roomId = roomId,
            initialRoomInfo = aRoomInfo(id = roomId, isDm = false, heroes = emptyList(), activeMembersCount = count),
            // A read that isn't wanted fails the test
            getMembersResult = { members ?: error("Members read for a room of $count") },
        )
        val me = aRoomMember(userId = A_SESSION_ID)
        val store = FakeAgentsStore().apply { givenOwnership(assistant, AgentOwnership.Own(anAgentCard(userId = assistant))) }
        fun guard(room: FakeBaseRoom) = DefaultAssistantChatGuard(aClient(room), store)
        // More than two: no chat with one assistant, and nothing is read
        assertThat(guard(aNamedRoom(count = 3)).allowsLeave(roomId)).isTrue()
        assertThat(guard(aNamedRoom(count = 2, Result.success(listOf(me, aRoomMember(assistant))))).allowsLeave(roomId)).isFalse()
        assertThat(guard(aNamedRoom(count = 2, Result.success(listOf(me, aRoomMember(UserId("@bob:spiral.md")))))).allowsLeave(roomId)).isTrue()
        // A read that fails, or doesn't hold as many as the count, can't tell
        assertThat(guard(aNamedRoom(count = 2, Result.failure(IllegalStateException()))).allowsLeave(roomId)).isFalse()
        val departed = List(5) { aRoomMember(UserId("@gone$it:spiral.md"), membership = RoomMembershipState.LEAVE) }
        assertThat(guard(aNamedRoom(count = 2, Result.success(departed + me))).allowsLeave(roomId)).isFalse()
    }

    @Test
    fun `just after a read, the answer held is used`() = runTest {
        val store = FakeAgentsStore().apply { givenOwnership(assistant, AgentOwnership.SomeoneElses) }
        assertThat(DefaultAssistantChatGuard(aClient(aDm(other = assistant)), store).allowsLeave(roomId, readsAgain = false)).isTrue()
        assertThat(store.reread).isEmpty()
    }

    @Test
    fun `a room that can't be read, or a direct one whose other side isn't known, isn't left`() = runTest {
        assertThat(DefaultAssistantChatGuard(FakeMatrixClient(), FakeAgentsStore()).allowsLeave(roomId)).isFalse()
        val unknown = FakeBaseRoom(roomId = roomId, initialRoomInfo = aRoomInfo(id = roomId, isDm = true, heroes = emptyList()))
        assertThat(DefaultAssistantChatGuard(aClient(unknown), FakeAgentsStore()).allowsLeave(roomId)).isFalse()
    }

    @Test
    fun `only someone else's agent is blocked, not an own one, nor one a failed read left unknown`() = runTest {
        val agent = UserId("@agent-shop:spiral.md")
        val cases = listOf(
            AgentOwnership.Own(anAgentCard(userId = assistant)) to false,
            AgentOwnership.Own(anAgentCard(userId = assistant, kind = AgentKind.Other)) to false,
            AgentOwnership.SomeoneElses to true,
            AgentOwnership.Unknown(isReading = false) to false,
        )
        for (target in listOf(assistant, agent)) {
            for ((ownership, allowed) in cases) {
                val store = FakeAgentsStore()
                store.givenOwnership(target, ownership)
                val guard = DefaultAssistantChatGuard(FakeMatrixClient(), store)
                assertThat(guard.allowsBlock(target)).isEqualTo(allowed)
                assertThat(store.reread).containsExactly(AgentsResource.Spaces)
                assertThat(store.shown).isEmpty()
            }
        }
    }

    @Test
    fun `an agent whose owner is still being read when the wait ends is neither blocked nor removed`() = runTest {
        val guard = DefaultAssistantChatGuard(FakeMatrixClient(), FakeAgentsStore())
        assertThat(guard.allowsBlock(assistant)).isFalse()
        assertThat(guard.allowsRemove(assistant)).isFalse()
        assertThat(guard.allowsRemove(UserId("@agent-shop:spiral.md"))).isTrue()
    }

    @Test
    fun `the own assistant is not removed, nor an assistant whose owner can't be told, the other agents are`() = runTest {
        val agent = UserId("@agent-shop:spiral.md")
        val cases = listOf(
            Triple(assistant, AgentOwnership.Own(anAgentCard(userId = assistant)), false),
            Triple(assistant, AgentOwnership.Unknown(isReading = false), false),
            Triple(assistant, AgentOwnership.SomeoneElses, true),
            Triple(agent, AgentOwnership.Own(anAgentCard(userId = agent, kind = AgentKind.Other)), true),
            Triple(agent, AgentOwnership.Unknown(isReading = false), true),
            // Only the card says which is the personal assistant
            Triple(agent, AgentOwnership.Own(anAgentCard(userId = agent)), false),
        )
        for ((target, ownership, allowed) in cases) {
            val store = FakeAgentsStore()
            store.givenOwnership(target, ownership)
            assertThat(DefaultAssistantChatGuard(FakeMatrixClient(), store).allowsRemove(target)).isEqualTo(allowed)
        }
    }

    @Test
    fun `a person is blocked and removed without a read`() = runTest {
        val store = FakeAgentsStore()
        val guard = DefaultAssistantChatGuard(FakeMatrixClient(), store)
        assertThat(guard.allowsBlock(UserId("@bob:spiral.md"))).isTrue()
        assertThat(guard.allowsRemove(UserId("@bob:spiral.md"))).isTrue()
        assertThat(store.reread).isEmpty()
    }

    private fun aDm(other: UserId) = FakeBaseRoom(
        roomId = roomId,
        initialRoomInfo = aRoomInfo(id = roomId, isDm = true),
        getDirectRoomMemberResult = { aRoomMember(userId = other) },
    )

    private fun aClient(room: FakeBaseRoom) = FakeMatrixClient().apply { givenGetRoomResult(roomId, room) }
}
