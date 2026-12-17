/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.Delivery

/** Its title is the string's name in iOS and in `spiral-strings`; `null` for upstream's generic error. */
@Immutable
enum class ApprovalAlert(val titleKey: String?) {
    SendFailed("screen_approval_detail_send_failed_title"),
    BlockFailed("screen_approval_detail_block_failed_title"),
    TargetBlocked("screen_approval_detail_target_blocked_title"),
    AgentPaused("screen_approval_detail_agent_paused_title"),
    AlreadyClosed("screen_approval_detail_already_closed_title"),
    NotFound("screen_approval_detail_not_found_title"),
    Generic(null),
}

/** What the card does when its alert closes. */
@Immutable
enum class AfterAlert {
    Close,

    /** Nothing was decided: the buttons are live again. */
    Stay,

    /** What happened isn't known: the card says it once it was read. */
    ReadAgain,

    /** Retry or cancel; nothing was decided. */
    Retry,
}

/** What the card does with an outcome (W5 § 5.3). */
@Immutable
sealed interface DecideCardResult {
    data object Close : DecideCardResult

    /** The person is blocked: the card says so, with one button. */
    data object StayBlocked : DecideCardResult

    data class Alert(val alert: ApprovalAlert, val then: AfterAlert) : DecideCardResult

    /** The answer says nothing about the owner's own tap, so neither does the card before it was read. */
    data object ReadAgain : DecideCardResult

    /** It waits already. */
    data object Nothing : DecideCardResult

    companion object {
        /** [wasUnclear]: an earlier answer of this opening was unclear. */
        fun of(
            context: ApprovalContext,
            decision: ApprovalDecision,
            outcome: DecideOutcome,
            wasUnclear: Boolean,
        ): DecideCardResult {
            val isBlocking = context is ApprovalContext.BlockRequest && decision == ApprovalDecision.Approve
            return when (outcome) {
                is DecideOutcome.Recorded -> when {
                    outcome.delivery == Delivery.SendFailed -> Alert(ApprovalAlert.SendFailed, AfterAlert.Close)
                    outcome.delivery == Delivery.Applied && isBlocking -> StayBlocked
                    else -> Close
                }
                DecideOutcome.TargetBlocked -> Alert(ApprovalAlert.TargetBlocked, AfterAlert.Close)
                DecideOutcome.NotFound -> Alert(ApprovalAlert.NotFound, AfterAlert.Close)
                DecideOutcome.AlreadyDecided -> if (wasUnclear) ReadAgain else Alert(ApprovalAlert.AlreadyClosed, AfterAlert.Close)
                DecideOutcome.AgentPaused -> Alert(ApprovalAlert.AgentPaused, AfterAlert.Stay)
                DecideOutcome.Unauthorized,
                is DecideOutcome.Refused -> Alert(ApprovalAlert.Generic, AfterAlert.ReadAgain)
                is DecideOutcome.NotActed -> Alert(ApprovalAlert.Generic, AfterAlert.Stay)
                is DecideOutcome.Unclear -> when {
                    // Here the server does say it: the block was not made.
                    outcome.status == INTERNAL_ERROR && isBlocking -> Alert(ApprovalAlert.BlockFailed, AfterAlert.Retry)
                    else -> Alert(ApprovalAlert.Generic, AfterAlert.ReadAgain)
                }
                DecideOutcome.InFlight -> Nothing
            }
        }

        private const val INTERNAL_ERROR = 500
    }
}
