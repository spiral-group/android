/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.libraries.agents.api.model.AgentId

/** The Agents tab's page an own agent's row or Settings opens, over the chat (W10 § 7.2). */
fun ownAgentRoute(agentId: AgentId, page: OwnAgentPage): HomeRoute = HomeRoute.Agents(
    when (page) {
        OwnAgentPage.Agent -> AgentsInitialTarget.Agent(agentId)
        OwnAgentPage.Activity -> AgentsInitialTarget.Activity(agentId)
        OwnAgentPage.Usage -> AgentsInitialTarget.Usage(agentId)
        OwnAgentPage.Chats -> AgentsInitialTarget.Chats(agentId)
    }
)
