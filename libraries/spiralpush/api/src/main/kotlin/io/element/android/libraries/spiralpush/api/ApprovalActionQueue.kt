/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.flow.Flow

/** What a button on an approval's notification decides. Never Edit (W1 § 8). */
enum class NotificationDecision { Approve, Reject }

/**
 * A tap on Approve or Reject of an approval's notification, kept until what it decided is known (W5 § 11.2).
 *
 * @property decision the button tapped.
 * @property isSending its decision was sent, or is being: whether it arrived is known only from the card.
 * @property isRunning a run in this process holds it now: while it is sending, the card takes no other decision.
 */
data class QueuedApprovalAction(val decision: NotificationDecision, val isSending: Boolean, val isRunning: Boolean)

/** The taps on approvals' notifications, as the card sees them. */
interface ApprovalActionQueue {
    /** The taps of [sessionId] that aren't answered yet, by approval id as the app compares them (lowercased). */
    fun actions(sessionId: SessionId): Flow<Map<String, QueuedApprovalAction>>

    /** The card decided [approvalId]: a tap still waiting for its run is dropped, so it sends nothing; one on its way stays. */
    suspend fun dropWaiting(sessionId: SessionId, approvalId: String)

    /**
     * A tap no run holds (its run was killed, or its answer was kept): the card is read and the tap settled or dropped, as the foreground
     * does. Sends nothing; does nothing while a run holds it.
     */
    suspend fun settleUnheld(sessionId: SessionId, approvalId: String)
}
