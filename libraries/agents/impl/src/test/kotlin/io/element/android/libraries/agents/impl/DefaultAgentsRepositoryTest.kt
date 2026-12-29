/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AgentDetailResponse
import io.element.android.libraries.agentplatform.api.model.ContactBlockView
import io.element.android.libraries.agentplatform.api.model.ContactBlocksResponse
import io.element.android.libraries.agentplatform.api.model.EditAgentRequest
import io.element.android.libraries.agentplatform.api.model.JoinRoomRequest
import io.element.android.libraries.agentplatform.api.model.JoinRoomResponse
import io.element.android.libraries.agentplatform.api.model.LastSeenRequest
import io.element.android.libraries.agentplatform.api.model.LastSeenResponse
import io.element.android.libraries.agentplatform.api.model.LeaveRoomRequest
import io.element.android.libraries.agentplatform.api.model.LeaveRoomResponse
import io.element.android.libraries.agentplatform.api.model.OwnerDmInvite
import io.element.android.libraries.agentplatform.api.model.OwnerDmMembership
import io.element.android.libraries.agentplatform.api.model.PersonaPatchBody
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeAgentSpacesApi
import io.element.android.libraries.agentplatform.test.rest.FakeAgentsApi
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.agentplatform.test.rest.FakeNotificationsApi
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AvatarEdit
import io.element.android.libraries.agents.api.model.VisitorPolicy
import io.element.android.libraries.agents.api.model.VoiceLanguage
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import kotlinx.coroutines.test.runTest
import org.junit.Test
import io.element.android.libraries.agents.api.OwnerDmInvite as Invite
import io.element.android.libraries.agents.api.OwnerDmMembership as Membership

class DefaultAgentsRepositoryTest {
    private val id = AgentId.of(AN_AGENT_ID)
    private val edits = mutableListOf<EditAgentRequest>()
    private var editAnswer: AgentPlatformResult<AgentDetailResponse> = aDetailResponse(displayName = "Bella").asSuccess()
    private val store = FakeAgentsStore()

    @Test
    fun `an edit sends only what changed, and a removed avatar says so`() = runTest {
        val repository = createRepository()
        repository.editAgent(id, AgentEdit(displayName = "Bella"))
        repository.editAgent(id, AgentEdit(avatar = AvatarEdit.Remove))
        repository.editAgent(id, AgentEdit(avatar = AvatarEdit.Set("mxc://s/a"), isPaused = false, isShownInSearch = true))
        repository.editAgent(id, AgentEdit(visitorPolicy = VisitorPolicy.Off, voiceLanguage = VoiceLanguage.English, tone = "Calm"))
        assertThat(edits).containsExactly(
            EditAgentRequest(displayName = "Bella"),
            EditAgentRequest(avatarMxc = ""),
            EditAgentRequest(avatarMxc = "mxc://s/a", paused = false, visibility = "public"),
            EditAgentRequest(persona = PersonaPatchBody(visitorPolicy = "off", tone = "Calm"), voiceLanguage = "en"),
        ).inOrder()
    }

    @Test
    fun `an edit's answer is in the store when it returns`() = runTest {
        assertThat(createRepository().editAgent(id, AgentEdit(displayName = "Bella"))).isEqualTo(AgentsResult.Success(Unit))
        assertThat(store.editedAgents.map { it.displayName }).containsExactly("Bella")
        assertThat(store.reread).isEmpty()
    }

    @Test
    fun `an edit that landed with an answer this build can't read is read again, and no failure`() = runTest {
        val answers = listOf(
            AgentPlatformResult.Failure(AgentPlatformError.Decoding("SerializationException")),
            aDetailResponse(userId = "assistant").asSuccess(),
        )
        for (answer in answers) {
            editAnswer = answer
            assertThat(createRepository().editAgent(id, AgentEdit(displayName = "Bella"))).isEqualTo(AgentsResult.Success(Unit))
        }
        assertThat(store.reread).containsExactly(AgentsResource.Agent(id), AgentsResource.Spaces, AgentsResource.Agent(id), AgentsResource.Spaces).inOrder()
        assertThat(store.editedAgents).isEmpty()
    }

    @Test
    fun `an edit the server took is done, though the store breaks over its answer`() = runTest {
        val broken = object : AgentsStore by store {
            override fun agentEdited(answer: AgentDetail): Unit = error("The store is closed")
            override suspend fun reread(resource: AgentsResource<*>): Unit = error("The store is closed")
        }
        val answers = listOf(editAnswer, AgentPlatformResult.Failure(AgentPlatformError.Decoding("SerializationException")))
        for (answer in answers) {
            editAnswer = answer
            assertThat(createRepository(store = broken).editAgent(id, AgentEdit(isPaused = false))).isEqualTo(AgentsResult.Success(Unit))
        }
    }

    @Test
    fun `an edit that failed writes nothing, and only one with a name is about the name`() = runTest {
        val repository = createRepository()
        editAnswer = httpFailure(503)
        assertThat(repository.editAgent(id, AgentEdit(displayName = "Bella"))).isEqualTo(AgentsResult.Failure(AgentsError.DisplayNameUnchecked))
        assertThat(repository.editAgent(id, AgentEdit(isPaused = true))).isEqualTo(AgentsResult.Failure(AgentsError.Server(503)))
        editAnswer = networkFailure()
        assertThat(repository.editAgent(id, AgentEdit(isPaused = true))).isEqualTo(AgentsResult.Failure(AgentsError.Transport))
        assertThat(store.editedAgents).isEmpty()
        assertThat(store.reread).isEmpty()
    }

    @Test
    fun `joining and leaving name the room`() = runTest {
        val join = lambdaRecorder { agent: String, request: JoinRoomRequest ->
            JoinRoomResponse(agent, request.room).asSuccess()
        }
        val leave = lambdaRecorder { agent: String, request: LeaveRoomRequest ->
            LeaveRoomResponse(agent, request.room).asSuccess()
        }
        val repository = createRepository(
            agents = FakeAgentsApi(joinRoomResult = join),
            leave = leave,
        )
        assertThat(repository.joinRoom(id, RoomId("!r:s"))).isEqualTo(AgentsResult.Success(Unit))
        assertThat(repository.leaveRoom(id, RoomId("!r:s"))).isEqualTo(AgentsResult.Success(Unit))
        join.assertions().isCalledOnce().with(value(AN_AGENT_ID), value(JoinRoomRequest("!r:s")))
        leave.assertions().isCalledOnce().with(value(AN_AGENT_ID), value(LeaveRoomRequest("!r:s")))
    }

    @Test
    fun `the person invited back into their chat with the agent gets its room, and every screen reads it reachable`() = runTest {
        val invite = lambdaRecorder { _: String -> OwnerDmInvite(OwnerDmMembership.INVITE, "!dm:spiral.md").asSuccess() }
        val repository = createRepository(agents = FakeAgentsApi(ownerDmInviteResult = invite))
        assertThat(repository.inviteOwnerToDm(id)).isEqualTo(AgentsResult.Success(Invite(RoomId("!dm:spiral.md"), Membership.Invited)))
        invite.assertions().isCalledOnce().with(value(AN_AGENT_ID))
        assertThat(store.ownerDmInvites).containsExactly(id to RoomId("!dm:spiral.md"))
    }

    @Test
    fun `the membership the platform answers is kept, and a newer one says either may come`() = runTest {
        var membership = OwnerDmMembership.JOIN
        val repository = createRepository(agents = FakeAgentsApi(ownerDmInviteResult = { OwnerDmInvite(membership, "!dm:spiral.md").asSuccess() }))
        assertThat(repository.inviteOwnerToDm(id).getOrNull()?.membership).isEqualTo(Membership.Joined)
        membership = OwnerDmMembership("knock")
        assertThat(repository.inviteOwnerToDm(id).getOrNull()?.membership).isEqualTo(Membership.Unknown)
    }

    @Test
    fun `an invite back that failed changes nothing, and a homeserver's refusal is told apart`() = runTest {
        var answer: AgentPlatformResult<OwnerDmInvite> = httpFailure(502, "/errors/homeserver-refused")
        val repository = createRepository(agents = FakeAgentsApi(ownerDmInviteResult = { answer }))
        assertThat(repository.inviteOwnerToDm(id)).isEqualTo(AgentsResult.Failure(AgentsError.HomeserverRefused))
        answer = httpFailure(409, "/errors/agent-paused")
        assertThat(repository.inviteOwnerToDm(id)).isEqualTo(AgentsResult.Failure(AgentsError.AgentPaused))
        answer = httpFailure(429, "/errors/too-many-requests")
        assertThat(repository.inviteOwnerToDm(id)).isEqualTo(AgentsResult.Failure(AgentsError.Server(429)))
        answer = httpFailure(502)
        assertThat(repository.inviteOwnerToDm(id)).isEqualTo(AgentsResult.Failure(AgentsError.Server(502)))
        assertThat(store.ownerDmInvites).isEmpty()
        // The invite went, but its room can't be read: nothing to open, and the agent is reachable
        answer = OwnerDmInvite(OwnerDmMembership.JOIN, "not a room").asSuccess()
        assertThat(repository.inviteOwnerToDm(id)).isEqualTo(AgentsResult.Failure(AgentsError.Transport))
        // ...and no room it names: Message opens what the device holds rather than the one the person left
        assertThat(store.ownerDmInvites).containsExactly(id to null)
    }

    @Test
    fun `a person unblocked leaves the list, and stays in it when that failed`() = runTest {
        val bob = "bob, whatever the platform calls them"
        createRepository(agents = FakeAgentsApi(deleteAgentBlocksResult = { _, _ -> httpFailure(500) })).unblock(id, bob)
        assertThat(store.removedBlocks).isEmpty()
        createRepository(agents = FakeAgentsApi(deleteAgentBlocksResult = { _, _ -> Unit.asSuccess() })).unblock(id, bob)
        assertThat(store.removedBlocks).containsExactly(id to bob)
    }

    @Test
    fun `the agents blocking a person are the platform's, and a failed read is a failure`() = runTest {
        val view = ContactBlockView(agentId = "AGENT-1", agentMxid = "@agent-1:spiral.md", agentName = "Ada", blockedAt = aTime)
        var answer: AgentPlatformResult<ContactBlocksResponse> = ContactBlocksResponse(listOf(view), "@bob:spiral.md").asSuccess()
        val repository = createRepository(me = FakeMeApi(listMyBlocksResult = { answer }))
        assertThat(repository.agentsBlocking("@bob:spiral.md")).isEqualTo(AgentsResult.Success(setOf(AgentId.of("agent-1"))))
        answer = httpFailure(500)
        assertThat(repository.agentsBlocking("@bob:spiral.md")).isEqualTo(AgentsResult.Failure(AgentsError.Server(500)))
    }

    @Test
    fun `seen is the server's clock, and a message gone already is dismissed`() = runTest {
        val seen = lambdaRecorder { _: LastSeenRequest -> LastSeenResponse(aTime).asSuccess() }
        var dismissed: AgentPlatformResult<Unit> = Unit.asSuccess()
        val repository = createRepository(
            notifications = FakeNotificationsApi(putLastSeenResult = seen, dismissVisitorMessageResult = { dismissed })
        )
        assertThat(repository.markNotificationsSeen()).isEqualTo(AgentsResult.Success(Unit))
        seen.assertions().isCalledOnce().with(value(LastSeenRequest(lastSeenAt = null)))

        assertThat(repository.dismissVisitorMessage("m1")).isEqualTo(AgentsResult.Success(Unit))
        dismissed = httpFailure(404)
        assertThat(repository.dismissVisitorMessage("m1")).isEqualTo(AgentsResult.Success(Unit))
        dismissed = httpFailure(500)
        assertThat(repository.dismissVisitorMessage("m1")).isEqualTo(AgentsResult.Failure(AgentsError.Server(500)))
    }

    private fun createRepository(
        agents: FakeAgentsApi = FakeAgentsApi(),
        notifications: FakeNotificationsApi = FakeNotificationsApi(),
        me: FakeMeApi = FakeMeApi(),
        leave: (String, LeaveRoomRequest) -> AgentPlatformResult<LeaveRoomResponse> =
            { _, _ -> error("not asked") },
        store: AgentsStore = this.store,
    ) = DefaultAgentsRepository(
        client = FakeAgentPlatformClient(
            agentSpaces = FakeAgentSpacesApi(
                editAgentResult = { _, request ->
                    edits += request
                    editAnswer
                },
                agentLeaveRoomResult = leave,
            ),
            agents = agents,
            notifications = notifications,
            me = me,
        ),
        store = store,
    )
}
