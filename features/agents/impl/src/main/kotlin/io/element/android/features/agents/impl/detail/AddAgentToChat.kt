/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import dev.zacsweers.metro.Inject
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.SpiralAgentGrantException
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Adds one of the person's agents to one of their chats (W5 § 4): the person invites it, then the platform has the agent accept, as
 * itself (ADR-0017, ADR-0082). The person never joins anything here: the platform's route is the agent's join, and the only one in
 * Spiral's code outside the repository (`KonsistSpiralJoinTest`).
 */
@Inject
class AddAgentToChat(
    private val matrixClient: MatrixClient,
    private val repository: AgentsRepository,
    private val store: AgentsStore,
    private val snackbarDispatcher: SnackbarDispatcher,
) {
    /**
     * The room's invite first lets the agent keep its own state (the grant), so an invite that failed stops here: the platform's join
     * would bring the agent in without it. Only an agent that the room says is invited already goes on to the join. An invite that
     * this did send is withdrawn when the join fails, but only while the room still says the agent is invited: a join that timed out
     * may have landed. An agent the first read found invited was invited before this attempt, so its invite is never withdrawn here.
     */
    suspend operator fun invoke(agentId: AgentId, agentUserId: UserId, roomId: RoomId): AddToChatState {
        val room = matrixClient.getJoinedRoom(roomId) ?: return AddToChatState.Failed
        return room.use {
            val member = room.getUpdatedMember(agentUserId).getOrNull()
            if (member?.membership == RoomMembershipState.JOIN) return@use AddToChatState.AlreadyInChat
            val invite = room.inviteUserById(agentUserId)
            // An invite that stood before this attempt (a member's) isn't this attempt's to take back, even when the re-invite succeeds
            val isInvitedByUs = invite.isSuccess && member?.membership != RoomMembershipState.INVITE
            // A grant that failed stops it even when the agent is invited already: it would join without the grant
            if (invite.exceptionOrNull() is SpiralAgentGrantException) return@use AddToChatState.Failed
            if (invite.isFailure && room.getUpdatedMember(agentUserId).getOrNull()?.membership != RoomMembershipState.INVITE) {
                return@use AddToChatState.Failed
            }
            when (repository.joinRoom(agentId, roomId)) {
                is AgentsResult.Success -> {
                    snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_agent_detail_added_to_chat))
                    coroutineScope {
                        launch { store.reread(AgentsResource.Agent(agentId)) }
                        launch { store.reread(AgentsResource.Spaces) }
                    }
                    AddToChatState.Idle
                }
                is AgentsResult.Failure -> {
                    val isStillInvited = room.getUpdatedMember(agentUserId).getOrNull()?.membership == RoomMembershipState.INVITE
                    if (isInvitedByUs && isStillInvited) {
                        room.kickUser(agentUserId).onFailure { Timber.w(it, "Couldn't withdraw the agent's invite") }
                    }
                    AddToChatState.Failed
                }
            }
        }
    }
}
