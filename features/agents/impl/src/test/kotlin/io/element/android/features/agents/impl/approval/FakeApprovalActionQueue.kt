/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.ApprovalActionQueue
import io.element.android.libraries.spiralpush.api.QueuedApprovalAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The notification taps of one session, as the tests set them. */
class FakeApprovalActionQueue : ApprovalActionQueue {
    val taps = MutableStateFlow<Map<String, QueuedApprovalAction>>(emptyMap())
    val dropped = mutableListOf<String>()
    val settled = mutableListOf<String>()

    /** What a settle of an unheld tap does to the taps, as the runner would. */
    var onSettle: (String) -> Unit = {}

    override fun actions(sessionId: SessionId): Flow<Map<String, QueuedApprovalAction>> = taps

    override suspend fun dropWaiting(sessionId: SessionId, approvalId: String) {
        dropped += approvalId
        taps.update { taps -> if (taps[approvalId]?.isSending == false) taps - approvalId else taps }
    }

    override suspend fun settleUnheld(sessionId: SessionId, approvalId: String) {
        settled += approvalId
        onSettle(approvalId)
    }
}
