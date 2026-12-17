/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl

import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.push
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.features.agents.impl.AgentsFlowNode.NavTarget
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.AN_APPROVAL_ID
import io.element.android.libraries.agents.test.A_VERIFICATION_ID
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

/** Where the Agents screens open, and the card's one place in the stack (W5 § 7). */
class AgentsRoutesTest {
    @Test
    fun `a card opened by way of the hub has the hub under it, otherwise it is the root`() {
        assertThat(AgentsInitialTarget.Approval(AN_APPROVAL_ID, viaHub = true).toBackStack())
            .containsExactly(NavTarget.Hub, NavTarget.Approval(AN_APPROVAL_ID))
            .inOrder()
        assertThat(AgentsInitialTarget.Approval(AN_APPROVAL_ID, viaHub = false).toBackStack())
            .containsExactly(NavTarget.Approval(AN_APPROVAL_ID))
        assertThat(AgentsInitialTarget.Hub.toBackStack()).containsExactly(NavTarget.Hub)
        assertThat(AgentsInitialTarget.Agent(AN_AGENT_ID).toBackStack()).containsExactly(NavTarget.Agent(AN_AGENT_ID))
    }

    @Test
    fun `a verification and an agent's activity open alone, the activity unfiltered`() {
        assertThat(AgentsInitialTarget.Verification(A_VERIFICATION_ID).toBackStack()).containsExactly(NavTarget.Verification(A_VERIFICATION_ID))
        assertThat(AgentsInitialTarget.Activity(AN_AGENT_ID).toBackStack()).containsExactly(NavTarget.Activity(AN_AGENT_ID, ActivityFilter.All))
    }

    @Test
    fun `the hub opens a card over itself`() {
        val backstack = BackStack<NavTarget>(initialElement = NavTarget.Hub, savedStateMap = null)
        backstack.openApproval(AN_APPROVAL_ID)
        assertThat(backstack.stack()).containsExactly(NavTarget.Hub, NavTarget.Approval(AN_APPROVAL_ID)).inOrder()
    }

    @Test
    fun `the same card opened again is the one already there`() {
        val backstack = BackStack<NavTarget>(initialElement = NavTarget.Hub, savedStateMap = null)
        backstack.openApproval(AN_APPROVAL_ID)
        backstack.push(NavTarget.InRoom(AN_AGENT_ID, RoomId("!room:spiral.md")))
        backstack.openApproval(AN_APPROVAL_ID)
        assertThat(backstack.stack()).containsExactly(NavTarget.Hub, NavTarget.Approval(AN_APPROVAL_ID)).inOrder()
        // Another card takes the place of the one open: one card at a time
        val other = ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000c")
        backstack.openApproval(other)
        assertThat(backstack.stack()).containsExactly(NavTarget.Hub, NavTarget.Approval(other)).inOrder()
    }

    private fun BackStack<NavTarget>.stack() = elements.value
        .filter { it.targetState != BackStack.State.DESTROYED }
        .map { it.key.navTarget }
}
