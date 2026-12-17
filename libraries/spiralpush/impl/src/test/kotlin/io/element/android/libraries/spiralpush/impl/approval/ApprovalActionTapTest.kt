/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import com.google.common.truth.Truth.assertThat
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralpush.api.NotificationDecision
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The tap's gates, in their order (W5 § 11.1, § 16 item 4). */
class ApprovalActionTapTest {
    private val calls = Calls()
    private val store = aStore()
    private val lockScreenService = FakeLockScreenService()
    private var isLocked = false

    private fun tap(signedIn: List<SessionId> = listOf(ALICE)) = ApprovalActionTap(
        sessionStore = InMemorySessionStore(initialList = signedIn.map { aSessionData(sessionId = it.value) }),
        deviceLock = { isLocked.also { calls.add("lock") } },
        lockScreenService = lockScreenService,
        // The write is one of the steps whose order is checked (A19-A21 § 6.4)
        store = object : ApprovalActionStore by store {
            override suspend fun putUnlessSending(entry: ApprovalActionEntry): Boolean =
                store.putUnlessSending(entry).also { calls.add("write ${entry.sessionId.value} ${entry.approvalId} $it") }
        },
        shade = RecordingShade(calls),
        work = { session, id -> calls.add("enqueue ${session.value} $id") },
        systemClock = { 1_000L },
        tapIds = { "t${calls.all.size}" },
    )

    private fun aTap(session: String? = ALICE.value, approval: String? = CARD, decision: NotificationDecision? = NotificationDecision.Approve) =
        ApprovalActionIntents.Tap(session, approval, decision)

    @Test
    fun `a tap is written, then its notification goes, then its run is asked for`() = runTest {
        assertThat(tap().onTap(aTap())).isEqualTo(ApprovalActionTap.Outcome.Queued)
        assertThat(calls.all).containsExactly(
            "lock",
            "write ${ALICE.value} $CARD true",
            "cancel ${ALICE.value} $CARD",
            "enqueue ${ALICE.value} $CARD",
        ).inOrder()
        assertThat(store.get(ALICE, CARD)).isEqualTo(anEntry(tapId = "t1", tappedAt = 1_000L))
    }

    @Test
    fun `an account not signed in gets nothing written and its notification goes`() = runTest {
        assertThat(tap(signedIn = listOf(BOB)).onTap(aTap())).isEqualTo(ApprovalActionTap.Outcome.SignedOut)
        assertThat(calls.all).containsExactly("cancel ${ALICE.value} $CARD")
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `an unknown account with no card cancels nothing`() = runTest {
        assertThat(tap(signedIn = listOf(BOB)).onTap(aTap(approval = " "))).isEqualTo(ApprovalActionTap.Outcome.SignedOut)
        assertThat(tap(signedIn = listOf(BOB)).onTap(aTap(approval = null))).isEqualTo(ApprovalActionTap.Outcome.SignedOut)
        assertThat(calls.all).isEmpty()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a tap without a decision or a card decides nothing`() = runTest {
        assertThat(tap().onTap(aTap(decision = null))).isEqualTo(ApprovalActionTap.Outcome.Unreadable)
        assertThat(tap().onTap(aTap(approval = null))).isEqualTo(ApprovalActionTap.Outcome.Unreadable)
        assertThat(tap().onTap(aTap(session = null))).isEqualTo(ApprovalActionTap.Outcome.SignedOut)
        assertThat(calls.all).isEmpty()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a locked phone keeps the notification without its buttons and writes nothing`() = runTest {
        isLocked = true
        assertThat(tap().onTap(aTap())).isEqualTo(ApprovalActionTap.Outcome.Locked)
        assertThat(calls.all).containsExactly("lock", "removeButtons ${ALICE.value} $CARD").inOrder()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `an app PIN keeps the notification without its buttons and writes nothing`() = runTest {
        lockScreenService.setIsPinSetup(true)
        assertThat(tap().onTap(aTap())).isEqualTo(ApprovalActionTap.Outcome.PinOn)
        assertThat(calls.all).containsExactly("lock", "removeButtons ${ALICE.value} $CARD").inOrder()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a tap while the card's decision is on its way changes nothing`() = runTest {
        store.putUnlessSending(anEntry(tapId = "first"))
        store.markSending(ALICE, CARD)
        assertThat(tap().onTap(aTap(decision = NotificationDecision.Reject))).isEqualTo(ApprovalActionTap.Outcome.AlreadySending)
        assertThat(calls.all).containsExactly("lock", "write ${ALICE.value} $CARD false").inOrder()
        assertThat(store.get(ALICE, CARD)).isEqualTo(anEntry(tapId = "first", state = ApprovalActionEntry.State.Sending))
    }

    @Test
    fun `a newer tap replaces a waiting one`() = runTest {
        store.putUnlessSending(anEntry(tapId = "first"))
        tap().onTap(aTap(approval = CARD.uppercase(), decision = NotificationDecision.Reject))
        assertThat(store.get(ALICE, CARD)?.decision).isEqualTo(NotificationDecision.Reject)
    }
}
