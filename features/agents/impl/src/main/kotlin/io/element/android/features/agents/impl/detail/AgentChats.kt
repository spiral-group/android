/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentPage
import io.element.android.libraries.agents.api.rules.agentRoomTitle
import io.element.android.libraries.agents.api.rules.deviceRoomName
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.map

/**
 * An agent's chats as its page and its chats screen list them (W5 § 4, 4.4), each named by the room-title rule: the owner's own chat
 * with the agent, the name on this device, or the server's.
 */
@Composable
internal fun agentChatsState(
    matrixClient: MatrixClient,
    agent: AgentsRead<AgentPage>,
    card: AgentCard?,
    agentUserId: UserId?,
    placeholderRows: (roomCount: Int?) -> Int,
): AgentChatsState {
    val ownerDmId by produceState<RoomId?>(initialValue = null, agentUserId) {
        value = agentUserId?.let { matrixClient.findDM(it).getOrNull() }
    }
    val deviceNames by remember {
        matrixClient.roomListService.allRooms.summaries.map { summaries ->
            summaries.associate { it.roomId to deviceRoomName(it.roomId.value, it.info.name) }
        }
    }.collectAsState(initial = emptyMap())
    return chats(agent, placeholderRows(card?.roomCount), ownerDmId, deviceNames)
}

private fun chats(
    agent: AgentsRead<AgentPage>,
    placeholderRows: Int,
    ownerDmId: RoomId?,
    deviceNames: Map<RoomId, String?>,
): AgentChatsState = when (agent) {
    AgentsRead.Loading -> AgentChatsState.Loading(count = placeholderRows)
    is AgentsRead.Failed -> AgentChatsState.Failed
    is AgentsRead.Loaded -> {
        val page = agent.value
        if (page.rooms.isEmpty()) {
            AgentChatsState.Empty
        } else {
            AgentChatsState.Rows(
                page.rooms.map { room ->
                    AgentChatRow(
                        roomId = room.roomId,
                        title = agentRoomTitle(
                            roomId = room.roomId.value,
                            ownerDmId = ownerDmId?.value,
                            isDm = room.isDm,
                            agentName = page.detail.displayName,
                            deviceName = deviceNames[room.roomId],
                            serverName = room.serverName,
                        ),
                        isDm = room.isDm,
                        tools = room.tools,
                    )
                }.toImmutableList()
            )
        }
    }
}
