/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import androidx.compose.runtime.Immutable
import io.element.android.features.agents.impl.common.ProfileName
import io.element.android.features.agents.impl.common.RoomLabel
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.agents.api.rules.AfterAlert
import io.element.android.libraries.agents.api.rules.ApprovalAlert
import io.element.android.libraries.agents.api.rules.ApprovalContext
import kotlin.time.Instant
import io.element.android.libraries.agents.api.model.ApprovalState as CardState

/**
 * A card the owner decides (W5 § 5). Its buttons are live only over the card as the server gave it in this opening, while it is
 * pending and nothing is on its way: see [canDecide].
 */
@Immutable
data class ApprovalState(
    val load: ApprovalLoad,
    /** The draft as the person is changing it; `null` when it isn't. */
    val editing: ApprovalEditing?,
    val decision: ApprovalDecisionState,
    /** Rule 2 of the implementation plan § 6.1, computed in the presenter only. Reject goes with it. */
    val canDecide: Boolean,
    /** Not for a block request that doesn't say whom it blocks. */
    val canApprove: Boolean,
    val canEdit: Boolean,
    /** For the expiry's words only. */
    val now: Instant,
    /** The card is done with: the screen closes. */
    val isClosed: Boolean,
    /** The card was pending in this opening and has closed since, as a later read says: how it ended is said to a screen reader. */
    val isClosedOnScreen: Boolean,
    val eventSink: (ApprovalEvent) -> Unit,
)

@Immutable
sealed interface ApprovalLoad {
    /** Never read: placeholders, and nothing can be decided. */
    data object Loading : ApprovalLoad

    /** Never read, and the read failed: the error with Retry. */
    data object Failed : ApprovalLoad

    /** [reread]: what became of a read after this one. Only [CardReread.None] can be decided over. */
    data class Loaded(val card: ApprovalCard, val reread: CardReread) : ApprovalLoad
}

@Immutable
enum class CardReread {
    None,

    /** Read again: the card is shown, read-only. */
    Reading,

    /** The card is shown, read-only, with Retry. */
    Failed,
}

/** What the card shows, with what is read beside it. */
@Immutable
data class ApprovalCard(
    val approval: Approval,
    /** Whom it is about; `null` when it names nobody. */
    val counterpart: Counterpart?,
    /** Where the agent would answer; `null` when it names no room. */
    val room: RoomLabel?,
    /** Where a person to be blocked wrote; for a block request only. */
    val blockRoom: BlockRoom?,
    /**
     * Whether the card's agent blocks a closed block request's person now, by the platform's blocks (`GET /me/blocks`); `null` until
     * they were read, or when the read failed: never a guess. The owner may have unblocked them since the approve, and a request that
     * closed unapproved may name someone another request blocked.
     */
    val agentBlocksThemNow: Boolean? = null,
    /** A closed block request's first read of the blocks is on its way: its top and bar hold placeholders, so they don't change. */
    val isReadingBlocks: Boolean = false,
) {
    val context: ApprovalContext get() = approval.context

    val status: CardStatus get() = when (val state = approval.state) {
        CardState.Pending -> CardStatus.Pending
        is CardState.Unknown -> CardStatus.Unknown
        is CardState.Edited -> CardStatus.Closed(finalText = state.newBody)
        CardState.Approved -> CardStatus.Closed(finalText = approval.draftBody)
        CardState.Rejected, CardState.Expired -> CardStatus.Closed(finalText = null)
    }

    /**
     * How a card that is no longer pending ended, said first on it as on iOS (operator, 2026-11-28); `null` while it is pending or newer
     * than this build. A block request that [isBlocked] says so in its banner instead.
     */
    val closedOutcome: ClosedOutcome? get() = if (context is ApprovalContext.BlockRequest) {
        when (approval.state) {
            CardState.Approved, is CardState.Edited -> ClosedOutcome.Approved
            CardState.Rejected -> ClosedOutcome.NotBlocked
            CardState.Expired -> ClosedOutcome.ClosedNobodyBlocked
            CardState.Pending, is CardState.Unknown -> null
        }
    } else {
        when (approval.state) {
            CardState.Approved -> if (isNotSent) ClosedOutcome.ApprovedNotSent else ClosedOutcome.Approved
            is CardState.Edited -> if (isNotSent) ClosedOutcome.ApprovedWithEditsNotSent else ClosedOutcome.ApprovedWithEdits
            CardState.Rejected -> ClosedOutcome.Rejected
            // The platform stores every other close as expired too: nothing was sent in any
            CardState.Expired -> ClosedOutcome.ClosedUnsent
            CardState.Pending, is CardState.Unknown -> null
        }
    }

    /**
     * A closed block request's person is blocked: approved before this opening and not unblocked since (read as blocked until the
     * blocks say otherwise), or blocked by another request. One approved in this opening is the decision's [ApprovalDecisionState.Blocked].
     */
    val isBlocked: Boolean get() = context is ApprovalContext.BlockRequest && when (approval.state) {
        CardState.Approved -> agentBlocksThemNow != false
        CardState.Expired -> agentBlocksThemNow == true
        else -> false
    }

    /** The closed card's message went out, as the platform says (`approval.delivery`): its heading is "Message sent". A block sends none. */
    val isMessageSent: Boolean get() = closedOutcome != null && context !is ApprovalContext.BlockRequest &&
        approval.messageDelivery == ApprovalMessageDelivery.Sent

    // Only the platform's word: `sending`, a value newer than this build or none read as the plain outcome
    private val isNotSent: Boolean get() = approval.messageDelivery == ApprovalMessageDelivery.NotSent
}

/** The line a closed card shows first, above its draft, with when it closed. */
@Immutable
enum class ClosedOutcome {
    Approved,
    ApprovedWithEdits,

    /** Approved, and the send failed: the decision stands, nothing resends it. */
    ApprovedNotSent,
    ApprovedWithEditsNotSent,
    Rejected,

    /** A block request the owner answered "Don't block". */
    NotBlocked,

    /** Expired, or closed by the platform; nothing was sent. */
    ClosedUnsent,

    /** A block request that closed unapproved, its person not blocked (one blocked by another request reads "Blocked"). */
    ClosedNobodyBlocked,
}

/** A person a card is about: their MXID always, their name once read. Never only the name. */
@Immutable
data class Counterpart(val userId: String, val name: ProfileName)

@Immutable
sealed interface BlockRoom {
    data object Direct : BlockRoom

    /** A group the owner is in. */
    data class Named(val name: String) : BlockRoom

    /** A group the owner isn't in, or doesn't know the name of. */
    data object Group : BlockRoom
}

@Immutable
sealed interface CardStatus {
    data object Pending : CardStatus

    /** Decided or expired: nothing to decide. [finalText] what was sent when it was approved. */
    data class Closed(val finalText: String?) : CardStatus

    /** Newer than this build: never pending. */
    data object Unknown : CardStatus
}

@Immutable
data class ApprovalEditing(val text: String) {
    /** What Save sends: trimmed, and nothing when blank. */
    val canSave: Boolean get() = text.isNotBlank()
}

@Immutable
sealed interface ApprovalDecisionState {
    data object Idle : ApprovalDecisionState

    /** The decision is on its way: every button waits, the pressed one spins. */
    data class Submitting(val decision: ApprovalDecision) : ApprovalDecisionState

    /** A block request approved: the banner says Blocked, and Done is the only button. */
    data object Blocked : ApprovalDecisionState

    data class Alert(val alert: ApprovalAlert, val then: AfterAlert) : ApprovalDecisionState
}

sealed interface ApprovalEvent {
    data object Approve : ApprovalEvent

    data object Reject : ApprovalEvent

    data object BeginEdit : ApprovalEvent

    data class EditChanged(val text: String) : ApprovalEvent

    data object CancelEdit : ApprovalEvent

    /** Save: approve with the edited words. */
    data object CommitEdit : ApprovalEvent

    data object RetryRead : ApprovalEvent

    /** The alert's own button: OK, Done, or Retry for a block that failed. */
    data object AlertConfirmed : ApprovalEvent

    /** Cancel, Back or a tap outside. */
    data object AlertDismissed : ApprovalEvent

    /** After a block, the only button. */
    data object Done : ApprovalEvent
}
