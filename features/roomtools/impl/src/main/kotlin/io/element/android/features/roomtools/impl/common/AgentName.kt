/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsRead

/**
 * The agent's name under a tools screen's title: the room's tools read, which lists the agent once it has joined and is read as the
 * screen opens; until it does, the agent's page as this session holds it, known before the join (iOS passes it in as the screen opens)
 * but perhaps from before a rename. Reads nothing itself.
 */
@Composable
internal fun AgentsStore.agentName(agentId: AgentId, tools: AgentsRead<RoomToolsRead>): String? {
    val held by remember(agentId) { read(AgentsResource.Agent(agentId)) }.collectAsState()
    return tools.valueOrNull()?.agent(agentId)?.displayName ?: held.valueOrNull()?.detail?.displayName
}
