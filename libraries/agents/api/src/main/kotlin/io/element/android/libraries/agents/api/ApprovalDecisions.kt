/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId

@Immutable
sealed interface ApprovalDecision {
    data object Approve : ApprovalDecision

    data object Reject : ApprovalDecision

    /** Approve with other words. Never for a block request. */
    data class Edit(val body: String) : ApprovalDecision
}

/** What became of the action behind a decision that is recorded. */
@Immutable
sealed interface Delivery {
    data object Sent : Delivery

    /** Rejected: nothing was to be sent. */
    data object NotSent : Delivery

    /** Nothing resends it, and deciding again can only answer that it is decided. */
    data object SendFailed : Delivery

    data object Deferred : Delivery

    /** Carried out, as a block is, without a message. */
    data object Applied : Delivery

    /** Newer than this build. The decision is recorded all the same. */
    data class Unknown(val kind: String) : Delivery
}

/** How a decision ended. Only [Unclear] doesn't know. */
@Immutable
sealed interface DecideOutcome {
    data class Recorded(val delivery: Delivery) : DecideOutcome

    /** The card was closed and nothing was sent. */
    data object TargetBlocked : DecideOutcome

    /** Nothing was decided. */
    data object AgentPaused : DecideOutcome

    /** Also by this person, if an earlier answer was [Unclear]. */
    data object AlreadyDecided : DecideOutcome

    data object NotFound : DecideOutcome

    /** Also with a newer token. */
    data object Unauthorized : DecideOutcome

    /** The server's last word: the same again gets the same. */
    data class Refused(val status: Int) : DecideOutcome

    /** Certainly not decided. @property status `null` when nothing left the device. */
    data class NotActed(val status: Int?) : DecideOutcome

    /**
     * It may be recorded: the decision is written before what follows it, and each of that can fail. Never reported as a result, and
     * never sent again by itself: [ApprovalDecisions.settle].
     */
    data class Unclear(val status: Int?) : DecideOutcome

    /** One for the same card is on its way; nothing was sent. */
    data object InFlight : DecideOutcome
}

/** What became of the message a decision sends. Nothing is called sent without the platform's word. */
enum class SettledMessage {
    /** The platform says it went out. */
    Sent,

    /** The decision sends none: a rejection, a block. */
    NoneToSend,

    /** The platform says it wasn't sent. */
    NotSent,

    /** The platform said nothing this build reads. */
    NotKnown,
}

/** What the card says after an unclear answer. */
@Immutable
sealed interface SettledOutcome {
    data object StillPending : SettledOutcome

    /** @property message what became of its message, by the platform's word only (`approval.delivery`). */
    data class DoneAsDecided(val message: SettledMessage) : SettledOutcome

    /**
     * Decided as asked, and its message is still on its way: what came of it is for a later look, once the platform knows. For A19-3's
     * notification actions, which keep such an attempt for their next report, as iOS's `ApprovalActionRunner` does.
     */
    data object StillSending : SettledOutcome

    /** Another way, or by someone else, or in a state newer than this build. */
    data object ClosedOtherwise : SettledOutcome

    data object NotFound : SettledOutcome

    data object NoAnswer : SettledOutcome
}

/**
 * The owner's decisions. The only way to one: nothing else in the app calls the route.
 *
 * A decision is sent once, and one per card at a time in the process, whoever asks: the card, a notification, two windows. Leaving the
 * screen that asked doesn't take it back.
 */
interface ApprovalDecisions {
    suspend fun fetch(id: ApprovalId): AgentsResult<Approval>

    suspend fun decide(id: ApprovalId, decision: ApprovalDecision): DecideOutcome

    /** Reads the card once; sends nothing. */
    suspend fun settle(id: ApprovalId, decision: ApprovalDecision, me: UserId): SettledOutcome
}

/** For work outside a session's screens, as a notification's. Inside them inject [ApprovalDecisions]. */
fun interface ApprovalDecisionsFactory {
    fun create(matrixClient: MatrixClient): ApprovalDecisions
}
