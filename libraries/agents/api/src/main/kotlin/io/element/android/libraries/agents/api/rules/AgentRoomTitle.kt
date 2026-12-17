/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import androidx.compose.runtime.Immutable

@Immutable
sealed interface AgentRoomTitle {
    /** Reads `screen_agent_room_owner_dm`. */
    data object OwnerDm : AgentRoomTitle

    data class Name(val name: String) : AgentRoomTitle

    /** Reads upstream's `common_no_room_name`. Never the room's id. */
    data object NoName : AgentRoomTitle
}

/**
 * How one of an agent's chats is called (W5 § 4.1). [ownerDmId] is the owner's own chat with the agent as this device knows it,
 * [deviceName] a [deviceRoomName], [serverName] the server's name for the room.
 */
fun agentRoomTitle(
    roomId: String,
    ownerDmId: String?,
    isDm: Boolean,
    agentName: String,
    deviceName: String?,
    serverName: String?,
): AgentRoomTitle = when {
    roomId == ownerDmId -> AgentRoomTitle.OwnerDm
    deviceName != null -> AgentRoomTitle.Name(deviceName)
    serverName == null -> AgentRoomTitle.NoName
    isDm -> AgentRoomTitle.Name(otherMember(serverName, agentName) ?: serverName)
    else -> AgentRoomTitle.Name(serverName)
}

/** The room's name on this device. A room without a name of its own can come named by its id, which is none. */
fun deviceRoomName(roomId: String, name: String?): String? = name?.trim()?.takeIf { it.isNotEmpty() && it != roomId }

/** The server names a chat without a name by its members, the agent and the person joined by an English "and". */
private fun otherMember(name: String, agentName: String): String? = when {
    name.startsWith(agentName + JOINER) -> name.removePrefix(agentName + JOINER)
    name.endsWith(JOINER + agentName) -> name.removeSuffix(JOINER + agentName)
    else -> null
}

private const val JOINER = " and "
