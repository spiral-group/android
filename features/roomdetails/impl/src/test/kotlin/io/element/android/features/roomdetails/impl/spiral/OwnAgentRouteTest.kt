/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.libraries.agents.api.model.AgentId
import org.junit.Test

/** Settings, Activity, AI limit and Chats of an own agent's chat open its pages on the Agents tab (W10 § 7.2). */
class OwnAgentRouteTest {
    private val pa = AgentId.of("pa-1")

    @Test
    fun `each own agent row opens its page`() {
        assertThat(ownAgentRoute(pa, OwnAgentPage.Agent)).isEqualTo(HomeRoute.Agents(AgentsInitialTarget.Agent(pa)))
        assertThat(ownAgentRoute(pa, OwnAgentPage.Activity)).isEqualTo(HomeRoute.Agents(AgentsInitialTarget.Activity(pa)))
        assertThat(ownAgentRoute(pa, OwnAgentPage.Usage)).isEqualTo(HomeRoute.Agents(AgentsInitialTarget.Usage(pa)))
        assertThat(ownAgentRoute(pa, OwnAgentPage.Chats)).isEqualTo(HomeRoute.Agents(AgentsInitialTarget.Chats(pa)))
    }
}
