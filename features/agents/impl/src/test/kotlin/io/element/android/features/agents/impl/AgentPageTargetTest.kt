/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.features.agents.impl.detail.AgentPageTarget
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.A_VERIFICATION_ID
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

/** What the agent's page opens is pushed on the same stack, for the same agent (W5 § 7). */
class AgentPageTargetTest {
    @Test
    fun `each way out of the agent's page names the agent`() {
        val room = RoomId("!room:spiral.md")
        val expected = mapOf(
            AgentPageTarget.Edit to AgentsFlowNode.NavTarget.Edit(AN_AGENT_ID),
            AgentPageTarget.Settings(AgentSettingsSection.Calls) to AgentsFlowNode.NavTarget.Settings(AN_AGENT_ID, AgentSettingsSection.Calls),
            AgentPageTarget.Activity(ActivityFilter.PendingConsent) to AgentsFlowNode.NavTarget.Activity(AN_AGENT_ID, ActivityFilter.PendingConsent),
            AgentPageTarget.Usage to AgentsFlowNode.NavTarget.Usage(AN_AGENT_ID),
            AgentPageTarget.Blocked to AgentsFlowNode.NavTarget.Blocked(AN_AGENT_ID),
            AgentPageTarget.Verification(A_VERIFICATION_ID) to AgentsFlowNode.NavTarget.Verification(A_VERIFICATION_ID),
            AgentPageTarget.InRoom(room) to AgentsFlowNode.NavTarget.InRoom(AN_AGENT_ID, room),
        )
        expected.forEach { (target, navTarget) -> assertThat(target.toNavTarget(AN_AGENT_ID)).isEqualTo(navTarget) }
    }
}
