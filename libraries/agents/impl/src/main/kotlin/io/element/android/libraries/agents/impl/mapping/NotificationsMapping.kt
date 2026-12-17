/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.mapping

import io.element.android.libraries.agentplatform.api.model.AgentActivityEntry
import io.element.android.libraries.agentplatform.api.model.ApprovalResponse
import io.element.android.libraries.agentplatform.api.model.ApprovalStateResponse
import io.element.android.libraries.agentplatform.api.model.NotificationsResponse
import io.element.android.libraries.agentplatform.api.model.VerificationApprovalResponse
import io.element.android.libraries.agentplatform.api.model.VisitorMessageResponse
import io.element.android.libraries.agents.api.model.ActivityOutcome
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentVerification
import io.element.android.libraries.agents.api.model.AgentVerificationState
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.agents.api.model.ApprovalState
import io.element.android.libraries.agents.api.model.NeedsAction
import io.element.android.libraries.agents.api.model.NeedsActionItem
import io.element.android.libraries.agents.api.model.SasEmoji
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.model.VisitorMessage
import io.element.android.libraries.agents.api.model.VisitorMessageKind
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.api.rules.ApprovalEscalation
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What waits and the visitors' entries only, so that a page of the hub and the badge's read of one moment are the same value. */
internal fun NotificationsResponse.toNeedsAction(): NeedsAction {
    val approvals = needsAction.approvals.map { NeedsActionItem.ApprovalCard(it.toApproval()) }
    val verifications = needsAction.verifications.map { NeedsActionItem.VerificationRequest(it.toVerification()) }
    return NeedsAction(
        items = (approvals + verifications).sortedByDescending { it.createdAt }.toImmutableList(),
        visitors = visitorMessages.map { it.toVisitorMessage() }.toImmutableList(),
    )
}

internal fun AgentActivityEntry.toRow() = ActivityRow(
    id = id.lowercase(),
    agentId = AgentId.of(agentId),
    capability = capabilityName,
    policyReason = policyReason,
    outcome = when (outcome) {
        "pending" -> ActivityOutcome.Pending
        "executed" -> ActivityOutcome.Executed
        "failed" -> ActivityOutcome.Failed
        "declined" -> ActivityOutcome.Declined
        "cancelled" -> ActivityOutcome.Cancelled
        "denied" -> ActivityOutcome.Denied
        "ignored" -> ActivityOutcome.Ignored
        else -> ActivityOutcome.Other
    },
    roomId = roomId?.takeIf { it.isNotEmpty() },
    approvalId = approvalId?.let { ApprovalId.of(it) },
    createdAt = createdAt,
)

private fun VisitorMessageResponse.toVisitorMessage() = VisitorMessage(
    id = id.lowercase(),
    agentId = AgentId.of(agentId),
    kind = when (kind) {
        "message" -> VisitorMessageKind.Message
        "missed_call" -> VisitorMessageKind.MissedCall
        else -> VisitorMessageKind.Other
    },
    visitorId = visitorMxid,
    roomId = roomId,
    body = body,
    createdAt = createdAt,
)

internal fun ApprovalResponse.toApproval(): Approval {
    val reason = escalationReason?.takeIf { it.isNotEmpty() }
    return Approval(
        id = ApprovalId.of(id),
        agentId = AgentId.of(agentId),
        draftBody = draftBody,
        targetRoomId = targetRoomId,
        state = when (val state = state) {
            ApprovalStateResponse.Pending -> ApprovalState.Pending
            ApprovalStateResponse.Approved -> ApprovalState.Approved
            ApprovalStateResponse.Rejected -> ApprovalState.Rejected
            is ApprovalStateResponse.Edited -> ApprovalState.Edited(state.newBody)
            ApprovalStateResponse.Expired -> ApprovalState.Expired
            is ApprovalStateResponse.Unknown -> ApprovalState.Unknown(state.status)
        },
        context = ApprovalContext.of(contextSnapshot, draftBody, targetRoomId),
        escalationReason = reason,
        escalation = ApprovalEscalation.of(
            reason = reason,
            contextKind = contextSnapshot.text("kind"),
            hasVisitor = !contextSnapshot.text("visitor_mxid").isNullOrEmpty(),
        ),
        createdAt = createdAt,
        expiresAt = expiresAt,
        decidedAt = decidedAt,
        decidedBy = decidedBy,
        messageDelivery = delivery?.let(ApprovalMessageDelivery::of),
    )
}

internal fun VerificationApprovalResponse.toVerification() = AgentVerification(
    id = VerificationId.of(id),
    agentId = AgentId.of(agentId),
    state = when (state) {
        "pending_dh_exchange" -> AgentVerificationState.Waiting
        "pending_owner" -> emojis
            ?.takeIf { it.size == SAS_EMOJI_COUNT }
            ?.let { AgentVerificationState.Review(it.map { emoji -> SasEmoji(emoji.glyph, emoji.description) }.toImmutableList()) }
            ?: AgentVerificationState.Waiting
        "awaiting_remote_done" -> AgentVerificationState.AwaitingRemoteDone
        "confirmed" -> AgentVerificationState.Confirmed
        "cancelled" -> AgentVerificationState.Cancelled(cancelCode)
        else -> AgentVerificationState.Unknown
    },
    requesterId = requesterUserId,
    requesterDeviceId = requesterDeviceId,
    createdAt = createdAt,
)

private fun Any.text(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private const val SAS_EMOJI_COUNT = 7
