/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiralpush.api.NotificationDecision

internal val ALICE = SessionId("@alice:spiral.md")
internal val BOB = SessionId("@bob:spiral.md")
internal const val CARD = "0d6e3c1a-9b7f-4c2e-8f10-7a5b2c9d1e00"

/** Every call the fakes see, in order, so that a test can read the order of the steps. */
internal class Calls {
    val all = mutableListOf<String>()

    fun add(call: String) {
        all += call
    }
}

internal class RecordingShade(private val calls: Calls = Calls()) : ApprovalActionShade {
    val notices = mutableListOf<Pair<String, ApprovalNotice>>()
    val cleared = mutableListOf<String>()
    var afterClear: (() -> Unit)? = null
    var afterPost: (() -> Unit)? = null

    override fun cancelApproval(sessionId: SessionId, approvalId: String) = calls.add("cancel ${sessionId.value} $approvalId")

    override fun removeButtons(sessionId: SessionId, approvalId: String) = calls.add("removeButtons ${sessionId.value} $approvalId")

    override fun post(sessionId: SessionId, approvalId: String, notice: ApprovalNotice) {
        notices += approvalId to notice
        calls.add("notice $approvalId $notice")
        afterPost?.invoke()
    }

    override fun clearNotice(sessionId: SessionId, approvalId: String) {
        cleared += approvalId
        calls.add("clearNotice $approvalId")
        afterClear?.invoke()
    }
}

internal fun aStore(sessionObserver: FakeSessionObserver = FakeSessionObserver()) =
    DataStoreApprovalActionStore(FakePreferenceDataStoreFactory(), sessionObserver)

internal fun anEntry(
    sessionId: SessionId = ALICE,
    approvalId: String = CARD,
    decision: NotificationDecision = NotificationDecision.Approve,
    tapId: String = "t1",
    tappedAt: Long = 0L,
    state: ApprovalActionEntry.State = ApprovalActionEntry.State.Waiting,
) = ApprovalActionEntry(sessionId, approvalId, decision, tapId, tappedAt, state)
