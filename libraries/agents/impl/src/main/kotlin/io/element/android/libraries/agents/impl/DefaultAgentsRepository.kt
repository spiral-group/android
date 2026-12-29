/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.model.EditAgentRequest
import io.element.android.libraries.agentplatform.api.model.JoinRoomRequest
import io.element.android.libraries.agentplatform.api.model.LastSeenRequest
import io.element.android.libraries.agentplatform.api.model.LeaveRoomRequest
import io.element.android.libraries.agentplatform.api.model.PersonaPatchBody
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.OwnerDmInvite
import io.element.android.libraries.agents.api.OwnerDmMembership
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AvatarEdit
import io.element.android.libraries.agents.api.model.toRoomIdOrNull
import io.element.android.libraries.agents.impl.mapping.toAgentsError
import io.element.android.libraries.agents.impl.mapping.toAgentsResult
import io.element.android.libraries.agents.impl.mapping.toDetail
import io.element.android.libraries.agents.impl.mapping.wire
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.RoomId
import timber.log.Timber
import io.element.android.libraries.agentplatform.api.model.OwnerDmMembership as WireMembership

@ContributesBinding(SessionScope::class)
class DefaultAgentsRepository(
    private val client: AgentPlatformClient,
    private val store: AgentsStore,
) : AgentsRepository {
    override suspend fun editAgent(id: AgentId, edit: AgentEdit): AgentsResult<Unit> = client.editAgent(id, edit, store)

    override suspend fun joinRoom(id: AgentId, roomId: RoomId): AgentsResult<Unit> =
        client.agents.joinRoom(id.value, JoinRoomRequest(roomId.value)).toAgentsResult { }

    override suspend fun leaveRoom(id: AgentId, roomId: RoomId): AgentsResult<Unit> =
        client.agentSpaces.agentLeaveRoom(id.value, LeaveRoomRequest(roomId.value)).toAgentsResult { }

    override suspend fun inviteOwnerToDm(id: AgentId): AgentsResult<OwnerDmInvite> {
        val answer = client.agents.ownerDmInvite(id.value).toAgentsResult { invite ->
            invite.roomId.toRoomIdOrNull()?.let { roomId ->
                OwnerDmInvite(
                    roomId = roomId,
                    membership = when (invite.membership) {
                        WireMembership.JOIN -> OwnerDmMembership.Joined
                        WireMembership.INVITE -> OwnerDmMembership.Invited
                        else -> OwnerDmMembership.Unknown
                    },
                )
            }
        }
        return when (answer) {
            is AgentsResult.Failure -> answer
            // A room id this build can't read: the invite went, but there is nothing to open
            is AgentsResult.Success -> {
                store.ownerDmInvited(id, answer.value?.roomId)
                answer.value?.let { AgentsResult.Success(it) } ?: AgentsResult.Failure(AgentsError.Transport)
            }
        }
    }

    override suspend fun agentsBlocking(contactId: String): AgentsResult<Set<AgentId>> =
        client.me.listMyBlocks(contactId).toAgentsResult { answer -> answer.blocks.map { AgentId.of(it.agentId) }.toSet() }

    override suspend fun unblock(id: AgentId, contactId: String): AgentsResult<Unit> =
        client.agents.deleteAgentBlocks(id.value, contactId).toAgentsResult { store.blockRemoved(id, contactId) }

    override suspend fun markNotificationsSeen(): AgentsResult<Unit> =
        client.notifications.putLastSeen(LastSeenRequest()).toAgentsResult { }

    override suspend fun dismissVisitorMessage(id: String): AgentsResult<Unit> {
        val result = client.notifications.dismissVisitorMessage(id).toAgentsResult { }
        return if (result == AgentsResult.Failure(AgentsError.NotFound)) AgentsResult.Success(Unit) else result
    }
}

/** Only what changed goes: the app's JSON leaves out what is `null`, so a removal has to be said. */
private fun AgentEdit.toRequest() = EditAgentRequest(
    avatarMxc = when (val avatar = avatar) {
        AvatarEdit.Remove -> ""
        is AvatarEdit.Set -> avatar.mxc
        null -> null
    },
    displayName = displayName,
    paused = isPaused,
    persona = PersonaPatchBody(
        greeting = greeting,
        ownerDisplayName = ownerDisplayName,
        tone = tone,
        visitorGreeting = visitorGreeting,
        visitorPolicy = visitorPolicy?.wire,
    ).takeIf { it != PersonaPatchBody() },
    visibility = isShownInSearch?.let { if (it) "public" else "private" },
    voiceLanguage = voiceLanguage?.wire,
)

/** The edit, and what [store] holds of the agent after it. */
internal suspend fun AgentPlatformClient.editAgent(id: AgentId, edit: AgentEdit, store: AgentsStore?): AgentsResult<Unit> {
    val result = agentSpaces.editAgent(id.value, edit.toRequest())
    val error = result.errorOrNull()
    if (error != null && error !is AgentPlatformError.Decoding) {
        return AgentsResult.Failure(error.toAgentsError(hadDisplayName = edit.displayName != null))
    }
    // The edit landed: neither an answer this build can't read, which is read again, nor a store that breaks over it is a failure
    runCatchingExceptions {
        when (val detail = result.getOrNull()?.toDetail()) {
            null -> listOf(AgentsResource.Agent(id), AgentsResource.Spaces).forEach { store?.reread(it) }
            else -> store?.agentEdited(detail)
        }
    }.onFailure { Timber.w("An edited agent couldn't be kept: %s", it.javaClass.simpleName) }
    return AgentsResult.Success(Unit)
}
