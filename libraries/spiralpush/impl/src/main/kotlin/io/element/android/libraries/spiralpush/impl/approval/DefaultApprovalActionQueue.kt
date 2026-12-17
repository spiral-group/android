/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.ApprovalActionQueue
import io.element.android.libraries.spiralpush.api.QueuedApprovalAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The taps as the card sees them: the store's, with whether a run of this process holds each now. */
@ContributesBinding(AppScope::class)
class DefaultApprovalActionQueue(
    private val store: ApprovalActionStore,
    private val runner: ApprovalActionRunner,
) : ApprovalActionQueue {
    override fun actions(sessionId: SessionId): Flow<Map<String, QueuedApprovalAction>> =
        combine(store.entries(sessionId), runner.running) { entries, running ->
            entries.associate { entry ->
                entry.approvalId to QueuedApprovalAction(
                    decision = entry.decision,
                    isSending = entry.state == ApprovalActionEntry.State.Sending,
                    isRunning = claimKey(entry.sessionId, entry.approvalId) in running,
                )
            }
        }.distinctUntilChanged()

    override suspend fun dropWaiting(sessionId: SessionId, approvalId: String) = store.dropWaiting(sessionId, approvalId)

    override suspend fun settleUnheld(sessionId: SessionId, approvalId: String) = runner.reportOne(sessionId, approvalId)
}
