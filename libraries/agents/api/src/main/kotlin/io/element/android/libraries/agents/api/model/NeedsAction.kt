/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Instant

/** What waits for the owner. */
@Immutable
sealed interface NeedsActionItem {
    val createdAt: Instant

    /** A preview only: a card is decided over what its own read says. */
    data class ApprovalCard(val approval: Approval) : NeedsActionItem {
        override val createdAt: Instant get() = approval.createdAt
    }

    data class VerificationRequest(val verification: AgentVerification) : NeedsActionItem {
        override val createdAt: Instant get() = verification.createdAt
    }
}

@Immutable
enum class VisitorMessageKind {
    Message,
    MissedCall,

    /** Newer than this build. */
    Other,
}

/** What an assistant kept of a person it doesn't answer. */
@Immutable
data class VisitorMessage(
    val id: String,
    val agentId: AgentId,
    val kind: VisitorMessageKind,
    val visitorId: String,
    val roomId: String,
    val body: String,
    val createdAt: Instant,
)

@Immutable
data class NeedsAction(
    /** Newest first. */
    val items: ImmutableList<NeedsActionItem>,
    /** Newest first. They don't count in a badge. */
    val visitors: ImmutableList<VisitorMessage>,
)
