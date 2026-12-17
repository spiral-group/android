/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableList

/**
 * An agent joined to a room, with its tools as the reader may see them. The ids are as the SDK's read gives them: an agent whose Matrix id
 * doesn't parse is kept, as the SDK keeps it; what needs a member (its avatar, profile, removal from the chat) has no [userId] to go by.
 */
@Immutable
data class RoomToolsAgent(
    val agentId: AgentId,
    val matrixUserId: String,
    val displayName: String,
    /** Null for a company agent, whose owner is its space. */
    val ownerMatrixUserId: String?,
    /** The server's word that the reader may change its tools. It alone decides, never [ownerMatrixUserId]. */
    val isMine: Boolean,
    val tools: ImmutableList<RoomTool>,
) {
    /** [matrixUserId] as a Matrix id; null when it isn't one. */
    val userId: UserId? get() = matrixUserId.toUserIdOrNull()
}

/**
 * `GET /rooms/{room}/tools`: only joined agents, in the server's order. Read by the SDK's rules
 * ([io.element.android.libraries.agents.api.tools.RoomToolsRules.parseRoomTools]), which keep every agent the server lists.
 */
@Immutable
data class RoomToolsRead(val roomId: RoomId, val agents: ImmutableList<RoomToolsAgent>) {
    fun agent(id: AgentId): RoomToolsAgent? = agents.firstOrNull { it.agentId == id }

    /** A tool by its row's identity (W6 § 2.1). */
    fun tool(agentId: AgentId, rowKey: String): RoomTool? = agent(agentId)?.tools?.firstOrNull { it.rowKey == rowKey }
}
