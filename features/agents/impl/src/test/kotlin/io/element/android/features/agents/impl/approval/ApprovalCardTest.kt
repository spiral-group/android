/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.test.anApproval
import org.junit.Test
import io.element.android.libraries.agents.api.model.ApprovalState as CardState

/** iOS's `ApprovalDetailScreenViewState.closedOutcome` and `isMessageSent` (1.0.4, `approval.delivery`). */
class ApprovalCardTest {
    private val edited = CardState.Edited("Words")

    @Test
    fun `a closed card says how it ended, and that its message wasn't sent only when the platform says so`() {
        val cases = listOf(
            Triple(CardState.Approved, null, ClosedOutcome.Approved),
            Triple(CardState.Approved, ApprovalMessageDelivery.Sent, ClosedOutcome.Approved),
            Triple(CardState.Approved, ApprovalMessageDelivery.Sending, ClosedOutcome.Approved),
            Triple(CardState.Approved, ApprovalMessageDelivery.Unknown("bounced"), ClosedOutcome.Approved),
            Triple(CardState.Approved, ApprovalMessageDelivery.NotSent, ClosedOutcome.ApprovedNotSent),
            Triple(edited, ApprovalMessageDelivery.Sent, ClosedOutcome.ApprovedWithEdits),
            Triple(edited, ApprovalMessageDelivery.Sending, ClosedOutcome.ApprovedWithEdits),
            Triple(edited, ApprovalMessageDelivery.NotSent, ClosedOutcome.ApprovedWithEditsNotSent),
            Triple(CardState.Rejected, null, ClosedOutcome.Rejected),
            Triple(CardState.Expired, null, ClosedOutcome.ClosedUnsent),
            Triple(CardState.Pending, null, null),
            Triple(CardState.Unknown("withdrawn"), null, null),
        )
        for ((state, delivery, expected) in cases) {
            assertWithMessage("$state, $delivery").that(aCard(state, delivery).closedOutcome).isEqualTo(expected)
        }
    }

    @Test
    fun `only a closed card whose message the platform says went out is headed Message sent`() {
        assertThat(aCard(CardState.Approved, ApprovalMessageDelivery.Sent).isMessageSent).isTrue()
        assertThat(aCard(edited, ApprovalMessageDelivery.Sent).isMessageSent).isTrue()
        assertThat(aCard(CardState.Approved, ApprovalMessageDelivery.Sending).isMessageSent).isFalse()
        assertThat(aCard(CardState.Approved, ApprovalMessageDelivery.NotSent).isMessageSent).isFalse()
        assertThat(aCard(CardState.Approved, null).isMessageSent).isFalse()
        // Not a closed card: the platform says nothing of a pending one, and a word for it changes nothing
        assertThat(aCard(CardState.Pending, ApprovalMessageDelivery.Sent).isMessageSent).isFalse()
    }

    @Test
    fun `a closed block request says Blocked by the agent's blocks, else how it ended, and sends no message`() {
        val block = ApprovalContext.BlockRequest(counterpart = "@spam:example.org", roomId = "!r:spiral.md", isDirect = true, reason = "Spam", message = null)
        // iOS `isBlocked` and `closedOutcome`: (state, blocks them now) -> (blocked, the row's outcome)
        val table = listOf(
            Triple(CardState.Approved, null, true) to ClosedOutcome.Approved,
            Triple(CardState.Approved, true, true) to ClosedOutcome.Approved,
            Triple(CardState.Approved, false, false) to ClosedOutcome.Approved,
            Triple(CardState.Expired, null, false) to ClosedOutcome.ClosedNobodyBlocked,
            Triple(CardState.Expired, true, true) to ClosedOutcome.ClosedNobodyBlocked,
            Triple(CardState.Expired, false, false) to ClosedOutcome.ClosedNobodyBlocked,
            Triple(CardState.Rejected, true, false) to ClosedOutcome.NotBlocked,
            Triple(CardState.Pending, true, false) to null,
        )
        for ((row, outcome) in table) {
            val (state, blocksNow, isBlocked) = row
            val card = aCard(state, ApprovalMessageDelivery.Sent, block).copy(agentBlocksThemNow = blocksNow)
            assertWithMessage("$row").that(card.isBlocked).isEqualTo(isBlocked)
            assertWithMessage("$row").that(card.closedOutcome).isEqualTo(outcome)
            assertWithMessage("$row").that(card.isMessageSent).isFalse()
        }
    }

    private fun aCard(state: CardState, delivery: ApprovalMessageDelivery?, context: ApprovalContext = ApprovalContext.Generic(null)) = ApprovalCard(
        approval = anApproval(state = state, context = context, messageDelivery = delivery),
        counterpart = null,
        room = null,
        blockRoom = null,
    )
}
