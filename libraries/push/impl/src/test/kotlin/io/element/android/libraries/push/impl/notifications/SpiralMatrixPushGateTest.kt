/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID_2
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableMessageEvent
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStore
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStoreFactory
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.spiralpush.api.SpiralSignOutState
import io.element.android.libraries.spiralrules.push.SpiralMatrixEvent
import io.element.android.libraries.spiralrules.push.SpiralMatrixPushDecision
import io.element.android.services.appnavstate.test.FakeAppNavigationStateService
import io.element.android.services.appnavstate.test.aNavigationState
import io.element.android.services.appnavstate.test.anAppNavigationState
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralMatrixPushGateTest {
    @Test
    fun `an account that signs out or is gone is ending, a signed-in one is not`() = runTest {
        assertThat(aSpiralMatrixPushGate().isEnding(A_SESSION_ID)).isFalse()
        assertThat(aSpiralMatrixPushGate(signOutState = SpiralSignOutState { true }).isEnding(A_SESSION_ID)).isTrue()
        assertThat(aSpiralMatrixPushGate(sessionStore = InMemorySessionStore()).isEnding(A_SESSION_ID)).isTrue()
    }

    @Test
    fun `the push store of an account that is gone is not read`() = runTest {
        var read = false
        val gate = aSpiralMatrixPushGate(
            sessionStore = InMemorySessionStore(),
            userPushStoreFactory = FakeUserPushStoreFactory {
                read = true
                FakeUserPushStore()
            },
        )
        val decision = gate.decide(A_SESSION_ID, SpiralMatrixEvent.Shown, aNotifiableMessageEvent())
        assertThat(decision).isEqualTo(SpiralMatrixPushDecision.Drop(SpiralMatrixPushDecision.Reason.SignedOut))
        assertThat(read).isFalse()
    }

    @Test
    fun `a message of the thread on screen is on screen, one of another thread of the room is not`() = runTest {
        val front = FakeAppNavigationStateService(anAppNavigationState(aNavigationState(A_SESSION_ID, A_ROOM_ID, A_THREAD_ID)))
        val gate = aSpiralMatrixPushGate(appNavigationStateService = front)
        assertThat(gate.decide(A_SESSION_ID, SpiralMatrixEvent.Shown, aNotifiableMessageEvent(threadId = A_THREAD_ID)))
            .isEqualTo(SpiralMatrixPushDecision.Drop(SpiralMatrixPushDecision.Reason.OnScreen))
        assertThat(gate.decide(A_SESSION_ID, SpiralMatrixEvent.Shown, aNotifiableMessageEvent(threadId = A_THREAD_ID_2)))
            .isEqualTo(SpiralMatrixPushDecision.Show(generic = false))
    }

    @Test
    fun `a redaction is nothing on screen, and isn't processed with notifications off`() = runTest {
        val front = FakeAppNavigationStateService(anAppNavigationState(aNavigationState(A_SESSION_ID, A_ROOM_ID)))
        assertThat(aSpiralMatrixPushGate(appNavigationStateService = front).decide(A_SESSION_ID, SpiralMatrixEvent.Shown, notifiable = null))
            .isEqualTo(SpiralMatrixPushDecision.Show(generic = false))
        val off = FakeUserPushStore().apply { setNotificationEnabledForDevice(false) }
        assertThat(aSpiralMatrixPushGate(userPushStoreFactory = FakeUserPushStoreFactory { off }).decide(A_SESSION_ID, SpiralMatrixEvent.Shown, null))
            .isEqualTo(SpiralMatrixPushDecision.Drop(SpiralMatrixPushDecision.Reason.NotAllowed))
    }
}
