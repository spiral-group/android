/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.libraries.agents.api.model.toUserIdOrNull
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.powerlevels.use
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRoomRead
import timber.log.Timber

/** The call's room, as the person's own client reaches it. */
interface AgentCenterRoom {
    /** Who is in the room or invited, and whether the person may remove others; null when it couldn't be read. */
    suspend fun read(): AgentCenterRoomRead?

    /** The person's own client invites the agent (ADR-0017). */
    suspend fun invite(agentUserId: String): Boolean

    /** The person's own client removes the agent (ADR-0082), with no reason; how a refused one stands to the room, for Rust to judge. */
    suspend fun kick(agentUserId: String): AgentCenterAnswer.Kick
}

/** Opens the room for each of its uses: an invite or a removal goes on when the call is over, and the call's own room is closed then. */
class MatrixAgentCenterRoom(
    private val matrixClient: MatrixClient,
    private val roomId: RoomId,
) : AgentCenterRoom {
    override suspend fun read(): AgentCenterRoomRead? {
        val read = matrixClient.getRoom(roomId)?.use { room ->
            // A read that fails leaves the members the device keeps, as on iOS; with none kept, nobody knows who is there
            runCatchingExceptions { room.updateMembers() }
            room.membersStateFlow.value.known()?.let { members ->
                AgentCenterRoomRead(
                    members = members
                        .filter { it.membership == RoomMembershipState.JOIN || it.membership == RoomMembershipState.INVITE }
                        .map { it.userId.value },
                    canKick = room.roomPermissions().use(false) { it.canOwnUserKick() },
                )
            }
        }
        if (read == null) Timber.w("Agent Center: the call's room couldn't be read")
        return read
    }

    /** Null when nobody was read: a read that fails with none kept leaves an empty list, not a missing one, and I at least am in the room. */
    private fun RoomMembersState.known(): List<RoomMember>? = roomMembers()?.takeIf { it.isNotEmpty() }

    override suspend fun invite(agentUserId: String): Boolean = inRoom("invite", agentUserId) { room, userId ->
        room.inviteUserById(userId)
    }

    override suspend fun kick(agentUserId: String): AgentCenterAnswer.Kick {
        var membership: RoomMembershipState? = null
        val isKicked = inRoom("removal", agentUserId) { room, userId ->
            room.kickUser(userId, reason = null).onFailure { membership = room.spiral.membershipOf(userId).getOrNull() }
        }
        return AgentCenterAnswer.Kick(isKicked, membership)
    }

    private suspend fun inRoom(what: String, agentUserId: String, write: suspend (JoinedRoom, UserId) -> Result<Unit>): Boolean {
        val userId = agentUserId.toUserIdOrNull() ?: return false
        val result = matrixClient.getJoinedRoom(roomId)?.use { write(it, userId) } ?: Result.failure(IllegalStateException("No room"))
        // The failure's kind only: the SDK's error names users and rooms
        result.onFailure { Timber.w("Agent Center: the %s failed: %s", what, it.javaClass.simpleName) }
        return result.isSuccess
    }
}
