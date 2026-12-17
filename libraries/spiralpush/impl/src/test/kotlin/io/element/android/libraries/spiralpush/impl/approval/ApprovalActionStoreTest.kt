/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiralpush.api.NotificationDecision
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The taps' store (W5 § 11.2): one per (session, approval), a waiting one replaced, a sending one never, gone with the session. */
class ApprovalActionStoreTest {
    @Test
    fun `a newer tap replaces a waiting one`() = runTest {
        val store = aStore()
        assertThat(store.putUnlessSending(anEntry(tapId = "t1", decision = NotificationDecision.Approve))).isTrue()
        assertThat(store.putUnlessSending(anEntry(tapId = "t2", decision = NotificationDecision.Reject))).isTrue()
        assertThat(store.all()).containsExactly(anEntry(tapId = "t2", decision = NotificationDecision.Reject))
    }

    @Test
    fun `a tap while one is sending writes nothing`() = runTest {
        val store = aStore()
        store.putUnlessSending(anEntry(tapId = "t1"))
        assertThat(store.markSending(ALICE, CARD)).isEqualTo(anEntry(tapId = "t1", state = ApprovalActionEntry.State.Sending))
        assertThat(store.putUnlessSending(anEntry(tapId = "t2", decision = NotificationDecision.Reject))).isFalse()
        assertThat(store.get(ALICE, CARD)).isEqualTo(anEntry(tapId = "t1", state = ApprovalActionEntry.State.Sending))
    }

    @Test
    fun `only a waiting tap is marked sending`() = runTest {
        val store = aStore()
        assertThat(store.markSending(ALICE, CARD)).isNull()
        store.putUnlessSending(anEntry())
        store.markSending(ALICE, CARD)
        assertThat(store.markSending(ALICE, CARD)).isNull()
    }

    @Test
    fun `the card drops a waiting tap and keeps one on its way`() = runTest {
        val store = aStore()
        store.putUnlessSending(anEntry())
        store.dropWaiting(ALICE, CARD.uppercase())
        assertThat(store.get(ALICE, CARD)).isNull()

        store.putUnlessSending(anEntry())
        store.markSending(ALICE, CARD)
        store.dropWaiting(ALICE, CARD)
        assertThat(store.get(ALICE, CARD)?.state).isEqualTo(ApprovalActionEntry.State.Sending)
    }

    @Test
    fun `ids are the app's lowercased ones and sessions are apart`() = runTest {
        val store = aStore()
        store.putUnlessSending(anEntry(approvalId = CARD.uppercase()))
        store.putUnlessSending(anEntry(sessionId = BOB))
        assertThat(store.get(ALICE, CARD)).isNotNull()
        assertThat(store.entries(ALICE).first()).containsExactly(anEntry())
        store.markSending(BOB, CARD)
        assertThat(store.entries(BOB).first()).containsExactly(anEntry(sessionId = BOB, state = ApprovalActionEntry.State.Sending))
    }

    @Test
    fun `removing a tap leaves a newer one of the card`() = runTest {
        val store = aStore()
        store.putUnlessSending(anEntry(tapId = "old"))
        store.putUnlessSending(anEntry(tapId = "new"))
        store.removeTap(anEntry(tapId = "old"))
        assertThat(store.get(ALICE, CARD)?.tapId).isEqualTo("new")
        store.removeTap(anEntry(tapId = "new"))
        assertThat(store.get(ALICE, CARD)).isNull()
    }

    @Test
    fun `a sign-in starts with no taps of that account, a late one of its last session included`() = runTest {
        val sessionObserver = FakeSessionObserver()
        val store = aStore(sessionObserver)
        store.putUnlessSending(anEntry())
        store.putUnlessSending(anEntry(sessionId = BOB))
        sessionObserver.onSessionCreated(ALICE.value)
        assertThat(store.all()).containsExactly(anEntry(sessionId = BOB))
    }

    @Test
    fun `a sign-out takes that account's taps only`() = runTest {
        val sessionObserver = FakeSessionObserver()
        val store = aStore(sessionObserver)
        store.putUnlessSending(anEntry())
        store.putUnlessSending(anEntry(sessionId = BOB))
        store.markSending(ALICE, CARD)
        sessionObserver.onSessionDeleted(ALICE.value)
        assertThat(store.all()).containsExactly(anEntry(sessionId = BOB))
    }
}
