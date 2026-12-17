/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.impl.spiral

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.di.CallBindings
import io.element.android.features.call.impl.notifications.aCallNotificationData
import io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver
import io.element.android.features.call.impl.ui.IncomingCallActivity
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test

/** K1–K3 § 6.3 rows 5 and 9: the ring's intents carry everything the registry needs, also after the process died. */
class DeclineCallBroadcastReceiverTest : RobolectricTest() {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val registry = FakeCallRegistry()

    @After
    fun tearDown() {
        DeclineCallBroadcastReceiver.bindingsOf = { error("not set") }
    }

    @Test
    fun `Decline hands the registry the ring's id and its own data`() = runTest {
        receive(DeclineCallBroadcastReceiver.ACTION_DECLINE)
        assertThat(registry.declined.single()).isEqualTo("ring-1" to aCallNotificationData().toRing())
        assertThat(registry.dismissed).isEmpty()
    }

    @Test
    fun `a swipe hands the registry the ring's deadline`() = runTest {
        receive(DeclineCallBroadcastReceiver.ACTION_DISMISS)
        assertThat(registry.dismissed.single()).isEqualTo(Triple("ring-1", aCallNotificationData().toRing(), 9_000L))
        assertThat(registry.declined).isEmpty()
    }

    private fun TestScope.receive(action: String) {
        val scope = this
        DeclineCallBroadcastReceiver.bindingsOf = {
            object : CallBindings {
                override fun inject(callActivity: IncomingCallActivity) = Unit

                override fun inject(declineCallBroadcastReceiver: DeclineCallBroadcastReceiver) {
                    declineCallBroadcastReceiver.registry = registry
                    declineCallBroadcastReceiver.appCoroutineScope = scope
                }
            }
        }
        val intent = Intent(context, DeclineCallBroadcastReceiver::class.java)
            .setAction(action)
            .putExtra(DeclineCallBroadcastReceiver.EXTRA_NOTIFICATION_DATA, aCallNotificationData())
        RingSlot(ringId = "ring-1", waiting = false, remainingMs = 30_000, deadlineElapsedMs = 9_000, isDm = true).putInto(intent)
        DeclineCallBroadcastReceiver().onReceive(context, intent)
        runCurrent()
    }
}
