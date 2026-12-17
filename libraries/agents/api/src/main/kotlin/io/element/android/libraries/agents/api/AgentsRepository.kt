/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.RoomId

/** The person's DM with their agent, given back: [membership] is theirs there now, as the platform says. */
data class OwnerDmInvite(val roomId: RoomId, val membership: OwnerDmMembership)

enum class OwnerDmMembership {
    /** They are in it: it opens as it is. */
    Joined,

    /** An invite waits for them to accept. */
    Invited,

    /** A value newer than this build: either may come. */
    Unknown,
}

/** The writes of the Agents tab; [AgentsStore] does the reads. What an answer says of them is in the store already when they return. */
interface AgentsRepository {
    /** Success once the server took it, also when its answer can't be read: the agent is then read again. */
    suspend fun editAgent(id: AgentId, edit: AgentEdit): AgentsResult<Unit>

    /** The agent accepts the invite the person sent it. */
    suspend fun joinRoom(id: AgentId, roomId: RoomId): AgentsResult<Unit>

    suspend fun leaveRoom(id: AgentId, roomId: RoomId): AgentsResult<Unit>

    /**
     * The platform gives the person back their DM with the agent (`POST /agents/{id}/owner-dm/invite`): they are invited again, never
     * joined (ADR-0017), and every screen holding the agent reads it reachable. Answers the room to open, which the sync may not have
     * brought yet, and what the person's membership there is now.
     */
    suspend fun inviteOwnerToDm(id: AgentId): AgentsResult<OwnerDmInvite>

    /**
     * Which of the person's agents block [contactId] now, as the platform says (`GET /me/blocks`). A read the store doesn't hold: a
     * closed block request reads it to say whether its person is blocked.
     */
    suspend fun agentsBlocking(contactId: String): AgentsResult<Set<AgentId>>

    /** Ends the agent's own block of a person; not the owner's. */
    suspend fun unblock(id: AgentId, contactId: String): AgentsResult<Unit>

    /** Opening the hub is the "seen" gesture; the server's clock says when. */
    suspend fun markNotificationsSeen(): AgentsResult<Unit>

    /** One that is gone already is dismissed. */
    suspend fun dismissVisitorMessage(id: String): AgentsResult<Unit>
}
