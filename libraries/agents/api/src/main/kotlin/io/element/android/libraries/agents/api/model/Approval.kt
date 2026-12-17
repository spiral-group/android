/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.api.rules.ApprovalEscalation
import kotlin.time.Instant

@Immutable
sealed interface ApprovalState {
    data object Pending : ApprovalState

    data object Approved : ApprovalState

    data object Rejected : ApprovalState

    data class Edited(val newBody: String) : ApprovalState

    data object Expired : ApprovalState

    /** Newer than this build, so never [Pending]: nothing can be decided. */
    data class Unknown(val status: String) : ApprovalState
}

/**
 * What became of an approved or edited card's message, as the platform says it (`approval.delivery`), by its own clock. The decide's
 * own delivery is what that one decide did, not this.
 */
@Immutable
sealed interface ApprovalMessageDelivery {
    /** Decided, no event recorded yet: the send may still be running. */
    data object Sending : ApprovalMessageDelivery

    /** Its event is recorded. */
    data object Sent : ApprovalMessageDelivery

    /** The send failed, or no event came within the platform's grace after the decision. */
    data object NotSent : ApprovalMessageDelivery

    /** Newer than this build: it says nothing this build can show. */
    data class Unknown(val value: String) : ApprovalMessageDelivery

    companion object {
        fun of(value: String): ApprovalMessageDelivery = when (value) {
            "sending" -> Sending
            "sent" -> Sent
            "not_sent" -> NotSent
            else -> Unknown(value)
        }
    }
}

/** A card the owner decides. */
@Immutable
data class Approval(
    val id: ApprovalId,
    val agentId: AgentId,
    val draftBody: String,
    val targetRoomId: String,
    val state: ApprovalState,
    val context: ApprovalContext,
    /** The server's tag; `null` when it gave none. */
    val escalationReason: String?,
    val escalation: ApprovalEscalation,
    val createdAt: Instant,
    /** For words only: the device's clock decides nothing. */
    val expiresAt: Instant?,
    /** When it was decided or closed, by the server's clock; for words only. */
    val decidedAt: Instant?,
    val decidedBy: String?,
    /** `null` for a card that sends no message (pending, rejected, expired, a block request). */
    val messageDelivery: ApprovalMessageDelivery?,
)
