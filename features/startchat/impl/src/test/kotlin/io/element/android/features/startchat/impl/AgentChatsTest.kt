/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.startchat.impl

import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.MessageDeadline
import io.element.android.libraries.agents.api.messageDeadline
import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentDetail
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.DynamicRoomList
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class AgentChatsTest {
    private val agent = UserId("@assistant-ann:spiral.md")
    private val otherAgent = AgentId.of("pa-2")
    private val inviteRoom = RoomId("!invite:spiral.md")

    @Test
    fun `a joined chat is the agent's chat`() = runTest {
        val client = FakeMatrixClient().apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
        assertThat(DefaultAgentChats(client, FakeAgentsStore()).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
    }

    @Test
    fun `a pending direct invite from the agent is its chat, and nothing else is`() = runTest {
        val summaries = listOf(
            anInvite(RoomId("!group:spiral.md"), isDirect = false),
            anInvite(inviteRoom, isDirect = true),
        )
        val client = aClient(summaries)
        assertThat(DefaultAgentChats(client, FakeAgentsStore()).find(agent, aDeadline())).isEqualTo(AgentChat.Found(inviteRoom))
    }

    @Test
    fun `without a chat, the person's own agent's is given back, and none is made for one whose owner can't be told`() = runTest {
        val cases = listOf(
            AgentOwnership.Own(anAgentCard(userId = agent)) to AgentChat.Own(AN_AGENT_ID),
            AgentOwnership.Own(anAgentCard(id = otherAgent, userId = agent, kind = AgentKind.Other)) to AgentChat.Own(otherAgent),
            AgentOwnership.Unknown(isReading = false) to AgentChat.NeverCreated,
            AgentOwnership.SomeoneElses to AgentChat.NotOurs,
        )
        for ((ownership, expected) in cases) {
            val store = FakeAgentsStore().apply { givenOwnership(agent, ownership) }
            assertThat(DefaultAgentChats(aClient(emptyList()), store).find(agent, aDeadline())).isEqualTo(expected)
            // The person's own agent's page is read too, for the owner DM it may name; here it never answers
            val page = (expected as? AgentChat.Own)?.let { AgentsResource.Agent(it.agentId) }
            assertThat(store.reread).containsExactlyElementsIn(listOfNotNull(AgentsResource.Spaces, page)).inOrder()
            assertThat(store.shown).isEmpty()
        }
    }

    @Test
    fun `while the person's own agent can't reach them, its chat is given back, never another chat with it`() = runTest {
        val otherDm = RoomId("!other-dm:spiral.md")
        val clients = listOf(
            aClient(emptyList()).apply { givenFindDmResult(Result.success(otherDm)) },
            aClient(listOf(anInvite(inviteRoom, isDirect = true))),
        )
        for (client in clients) {
            val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(isOwnerDmReachable = false))) }
            assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
            // Both were held: nothing is read
            assertThat(store.reread).isEmpty()
            assertThat(store.shown).isEmpty()
        }
    }

    @Test
    fun `while the person's own agent reaches them, its pending invite opens before another chat they are joined to`() = runTest {
        val client = aClient(listOf(anInvite(inviteRoom, isDirect = true))).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
        val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(isOwnerDmReachable = true))) }
        assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(inviteRoom))
    }

    @Test
    fun `while the person's own agent reaches them and no invite is pending, its chat on the device is opened`() = runTest {
        val client = aClient(emptyList()).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
        val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(isOwnerDmReachable = true))) }
        assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
    }

    @Test
    fun `while the page names the reachable owner DM, the profile opens it, never another chat with the agent`() = runTest {
        for (membership in listOf(CurrentUserMembership.JOINED, CurrentUserMembership.INVITED)) {
            val client = aClient(listOf(anInvite(inviteRoom, isDirect = true), aRoom(namedDm, membership)))
                .apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
            val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(ownerDmRoomId = namedDm))) }
            assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(namedDm))
        }
    }

    @Test
    fun `the owner DM the page names is waited for up to 3 seconds, then the platform gives it back, never another chat`() = runTest {
        val rooms = MutableStateFlow(listOf(anInvite(inviteRoom, isDirect = true)))
        val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(ownerDmRoomId = namedDm))) }
        // It comes in time
        val arriving = async { DefaultAgentChats(aClient(rooms), store).find(agent, aDeadline()) }
        advanceTimeBy(2.seconds)
        assertThat(arriving.isCompleted).isFalse()
        rooms.value += aRoom(namedDm, CurrentUserMembership.JOINED)
        assertThat(arriving.await()).isEqualTo(AgentChat.Found(namedDm))
        // It doesn't: the platform gives it back, though another invite from the agent is on the device (iOS lane P, 76570dc35)
        rooms.value = listOf(anInvite(inviteRoom, isDirect = true))
        val start = currentTime
        assertThat(DefaultAgentChats(aClient(rooms), store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
        assertThat(currentTime - start).isEqualTo(3_000)
    }

    @Test
    fun `an owner DM the page names that the person left isn't opened nor waited for, and the platform gives it back`() = runTest {
        for (membership in listOf(CurrentUserMembership.LEFT, CurrentUserMembership.BANNED)) {
            // The room list leaves out rooms the person left: the room's own membership says it
            val client = aClient(emptyList()).apply {
                givenFindDmResult(Result.success(A_ROOM_ID))
                getRoomInfoLambda = { Result.success(aRoom(namedDm, membership).info) }
            }
            val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(ownerDmRoomId = namedDm))) }
            val start = currentTime
            assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
            assertThat(currentTime - start).isEqualTo(0)
        }
    }

    @Test
    fun `a named owner DM the person left is given back by the platform though nothing in it names the agent any more`() = runTest {
        // A left room has no inviter, and the SDK may list no heroes for it
        val left = aRoomInfo(id = namedDm, isDirect = false, currentUserMembership = CurrentUserMembership.LEFT, inviter = null, heroes = emptyList())
        val client = aClient(emptyList()).apply {
            givenFindDmResult(Result.success(A_ROOM_ID))
            getRoomInfoLambda = { Result.success(left) }
        }
        val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(ownerDmRoomId = namedDm))) }
        assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
    }

    @Test
    fun `a room the page names that isn't a direct room with the agent isn't trusted, and what the device holds opens`() = runTest {
        val group = aRoomSummary(aRoomInfo(id = namedDm, isDirect = false, currentUserMembership = CurrentUserMembership.JOINED))
        val someoneElses = aRoomSummary(
            aRoomInfo(
                id = namedDm,
                isDirect = true,
                currentUserMembership = CurrentUserMembership.JOINED,
                inviter = aRoomMember(UserId("@bob:spiral.md")),
            ),
        )
        for (named in listOf(group, someoneElses)) {
            val client = aClient(listOf(named)).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
            val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(ownerDmRoomId = namedDm))) }
            val start = currentTime
            assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
            assertThat(currentTime - start).isEqualTo(0)
        }
    }

    @Test
    fun `each wait takes half of Message's time left, so the page read stops at 7_5 seconds of 15`() = runTest {
        val client = aClient(emptyList()).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
        val store = anOwnAgentStore().apply { givenRead(agentPage, AgentsRead.Loading) }
        assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
        assertThat(currentTime).isEqualTo(7_500)
        // With 4 seconds left, the page gets 2
        val late = MessageDeadline(testTimeSource.markNow() + 4.seconds)
        val start = currentTime
        assertThat(DefaultAgentChats(client, store).find(agent, late)).isEqualTo(AgentChat.Found(A_ROOM_ID))
        assertThat(currentTime - start).isEqualTo(2_000)
    }

    @Test
    fun `with nothing on the device, the owner DM the page names opens when it comes, else the platform gives it back`() = runTest {
        val rooms = MutableStateFlow(emptyList<RoomSummary>())
        val store = anOwnAgentStore().apply { givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(ownerDmRoomId = namedDm))) }
        assertThat(DefaultAgentChats(aClient(rooms), store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
        val arriving = async { DefaultAgentChats(aClient(rooms), store).find(agent, aDeadline()) }
        advanceTimeBy(1.seconds)
        rooms.value = listOf(aRoom(namedDm, CurrentUserMembership.INVITED))
        assertThat(arriving.await()).isEqualTo(AgentChat.Found(namedDm))
    }

    @Test
    fun `while the person's own agent can't reach them, the owner DM the page names isn't opened`() = runTest {
        val client = aClient(listOf(aRoom(namedDm, CurrentUserMembership.JOINED))).apply { givenFindDmResult(Result.success(namedDm)) }
        val store = anOwnAgentStore().apply {
            givenLoaded(agentPage, anAgentPage(detail = anAgentDetail(isOwnerDmReachable = false, ownerDmRoomId = namedDm)))
        }
        assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
    }

    @Test
    fun `when the page can't say whether the person's own agent reaches them, the chat on the device opens and nobody is re-invited`() =
        runTest {
            // A failed read, and one that never answers within the bound
            val reads = listOf<AgentsRead<Nothing>>(AgentsRead.Failed(AgentsError.Transport), AgentsRead.Loading)
            for (read in reads) {
                val client = aClient(emptyList()).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
                val store = anOwnAgentStore().apply { givenRead(agentPage, read) }
                assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
                assertThat(store.reread).containsExactly(agentPage)
                assertThat(store.shown).isEmpty()
            }
        }

    @Test
    fun `while whose the agent is can't be told, a held page naming the reachable owner DM opens it, never another chat`() = runTest {
        val rooms = MutableStateFlow(listOf(anInvite(inviteRoom, isDirect = true)))
        val store = anUnknownOwnerStore(anAgentDetail(userId = agent, ownerDmRoomId = namedDm))
        // A joined chat with the agent on the device, and another invite from it: neither opens
        val arriving = async { DefaultAgentChats(aClient(rooms).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }, store).find(agent, aDeadline()) }
        advanceTimeBy(1.seconds)
        rooms.value += aRoom(namedDm, CurrentUserMembership.INVITED)
        assertThat(arriving.await()).isEqualTo(AgentChat.Found(namedDm))
        // Nothing on the device either: the same
        rooms.value = listOf(aRoom(namedDm, CurrentUserMembership.JOINED))
        assertThat(DefaultAgentChats(aClient(rooms), store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(namedDm))
    }

    @Test
    fun `while whose the agent is can't be told, a held owner DM that doesn't come is given back by the platform`() = runTest {
        val store = anUnknownOwnerStore(anAgentDetail(userId = agent, ownerDmRoomId = namedDm))
        for (client in listOf(aClient(emptyList()).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }, aClient(emptyList()))) {
            val start = currentTime
            assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
            // The 3 s wait, after the spaces were asked again in vain
            assertThat(currentTime - start).isIn(Range.closed(3_000L, 3_010L))
        }
    }

    @Test
    fun `while whose the agent is can't be told, a held page saying it can't reach the person has the platform give the chat back`() =
        runTest {
            val store = anUnknownOwnerStore(anAgentDetail(userId = agent, isOwnerDmReachable = false))
            val client = aClient(emptyList()).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
            assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
            assertThat(DefaultAgentChats(aClient(emptyList()), store).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
        }

    @Test
    fun `while whose the agent is can't be told, a held page naming no room leaves the device's order`() = runTest {
        val store = anUnknownOwnerStore(anAgentDetail(userId = agent, ownerDmRoomId = null))
        val client = aClient(emptyList()).apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
        assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
        assertThat(DefaultAgentChats(aClient(emptyList()), store).find(agent, aDeadline())).isEqualTo(AgentChat.NeverCreated)
    }

    @Test
    fun `when the room list can't be read, a held page still has the owner DM given back or opened, as iOS`() = runTest {
        val unreachable = anUnknownOwnerStore(anAgentDetail(userId = agent, isOwnerDmReachable = false))
        assertThat(DefaultAgentChats(aClientWithoutRoomList(), unreachable).find(agent, aDeadline())).isEqualTo(AgentChat.Own(AN_AGENT_ID))
        val named = anUnknownOwnerStore(anAgentDetail(userId = agent, ownerDmRoomId = namedDm))
        val client = aClientWithoutRoomList().apply { getRoomInfoLambda = { Result.success(aRoom(namedDm, CurrentUserMembership.JOINED).info) } }
        assertThat(DefaultAgentChats(client, named).find(agent, aDeadline())).isEqualTo(AgentChat.Found(namedDm))
        // Without a held page, nothing is made
        assertThat(DefaultAgentChats(aClientWithoutRoomList(), FakeAgentsStore()).find(agent, aDeadline())).isEqualTo(AgentChat.NeverCreated)
    }

    @Test
    fun `someone else's agent's chat on the device opens with nothing read when its owner is held`() = runTest {
        val client = FakeMatrixClient().apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
        val store = FakeAgentsStore().apply { givenOwnership(agent, AgentOwnership.SomeoneElses) }
        assertThat(DefaultAgentChats(client, store).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
        assertThat(store.reread).isEmpty()
    }

    @Test
    fun `an agent's chat on the device opens when its owner can't be told, or the read of spaces doesn't answer`() = runTest {
        val client = FakeMatrixClient().apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
        val failed = FakeAgentsStore().apply { givenOwnership(agent, AgentOwnership.Unknown(isReading = false)) }
        assertThat(DefaultAgentChats(client, failed).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
        assertThat(failed.reread).containsExactly(AgentsResource.Spaces)
        val silent = FakeAgentsStore(rereadResult = { awaitCancellation() })
        assertThat(DefaultAgentChats(client, silent).find(agent, aDeadline())).isEqualTo(AgentChat.Found(A_ROOM_ID))
        assertThat(silent.shown).isEmpty()
    }

    private val agentPage = AgentsResource.Agent(AN_AGENT_ID)

    private fun TestScope.aDeadline() = MessageDeadline(testTimeSource.markNow() + messageDeadline)

    private fun anUnknownOwnerStore(detail: AgentDetail) = FakeAgentsStore().apply {
        givenOwnership(agent, AgentOwnership.Unknown(isReading = false))
        givenLoaded(agentPage, anAgentPage(detail = detail))
    }

    private fun anOwnAgentStore() = FakeAgentsStore().apply { givenOwnership(agent, AgentOwnership.Own(anAgentCard(userId = agent))) }

    private fun anInvite(roomId: RoomId, isDirect: Boolean) = aRoomSummary(
        aRoomInfo(id = roomId, isDirect = isDirect, currentUserMembership = CurrentUserMembership.INVITED, inviter = aRoomMember(agent)),
    )

    private val namedDm = RoomId("!owner-dm:spiral.md")

    private fun aRoom(roomId: RoomId, membership: CurrentUserMembership) = aRoomSummary(
        aRoomInfo(id = roomId, isDirect = true, currentUserMembership = membership, inviter = aRoomMember(agent)),
    )

    private fun aClient(summaries: List<RoomSummary>) = aClient(MutableStateFlow(summaries))

    /** A room list that never comes. */
    private fun aClientWithoutRoomList() = FakeMatrixClient(
        roomListService = FakeRoomListService(
            createRoomListLambda = {
                object : DynamicRoomList by FakeDynamicRoomList() {
                    override val summaries = MutableSharedFlow<List<RoomSummary>>()
                }
            },
        ),
    ).apply { givenFindDmResult(Result.success(null)) }

    private fun aClient(summaries: MutableStateFlow<List<RoomSummary>>) = FakeMatrixClient(
        roomListService = FakeRoomListService(createRoomListLambda = { FakeDynamicRoomList(summaries = summaries) }),
    ).apply { givenFindDmResult(Result.success(null)) }
}
