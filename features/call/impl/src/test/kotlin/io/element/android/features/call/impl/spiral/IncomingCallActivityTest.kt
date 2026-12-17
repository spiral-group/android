/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.impl.spiral

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import androidx.core.content.getSystemService
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.di.CallBindings
import io.element.android.features.call.impl.notifications.aCallNotificationData
import io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver
import io.element.android.features.call.impl.ui.IncomingCallActivity
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowLooper

/** The ring's screen answers (K1–K3 § 6.5): the microphone first, the keyguard before it, the answer in onResume, never twice. */
class IncomingCallActivityTest : RobolectricTest() {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val registry = FakeCallRegistry()
    private val ring = CallRef("ring-1", A_SESSION_ID.value, A_ROOM_ID.value, AN_EVENT_ID.value)

    @Before
    fun setUp() {
        registry.slots.value = Slots(ringing = ring)
        IncomingCallActivity.bindingsOf = {
            object : CallBindings {
                override fun inject(callActivity: IncomingCallActivity) {
                    callActivity.registry = registry
                    callActivity.appPreferencesStore = InMemoryAppPreferencesStore()
                    callActivity.featureFlagService = FakeFeatureFlagService()
                    callActivity.enterpriseService = FakeEnterpriseService()
                    callActivity.buildMeta = aBuildMeta()
                    callActivity.appCoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
                }

                override fun inject(declineCallBroadcastReceiver: DeclineCallBroadcastReceiver) = Unit
            }
        }
    }

    @After
    fun tearDown() {
        IncomingCallActivity.bindingsOf = { error("not set") }
    }

    @Test
    fun `Answer from the notification, with the microphone granted, answers once resumed and opens the call`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        registry.answerResult.complete(CallStart.Started("ring-1"))
        val screen = launch(answer = true)
        assertThat(registry.answered).containsExactly("ring-1")
        val opened = shadowOf(app).nextStartedActivity
        assertThat(opened.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
        assertThat(screen.get().isFinishing).isTrue()
    }

    @Test
    fun `without the microphone it asks once, however many times it resumes, and answers nothing yet`() {
        val screen = launch(answer = true)
        val first = shadowOf(screen.get()).lastRequestedPermission
        assertThat(first.requestedPermissions).asList().contains(Manifest.permission.RECORD_AUDIO)
        // The permission's dialog pauses the screen and resumes it: no second dialog behind the first
        screen.pause().resume()
        idle()
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isSameInstanceAs(first)
        assertThat(registry.answered).isEmpty()
    }

    @Test
    fun `on a locked phone the keyguard goes first, and no permission is asked until it is gone`() {
        shadowOf(app.getSystemService<KeyguardManager>()).setKeyguardLocked(true)
        val screen = launch(answer = true)
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isNull()
        assertThat(registry.answered).isEmpty()
    }

    @Test
    fun `the screen leaves when its ring is over`() {
        val screen = launch(answer = false)
        registry.slots.value = Slots()
        idle()
        assertThat(screen.get().isFinishing).isTrue()
    }

    // Review of K3b: Accept, then Decline or Back while the answer opens: the answer goes first, nothing is cut in half
    @Test
    fun `while the answer is under way, Back and Decline wait for it`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch(answer = true)
        assertThat(registry.answered).containsExactly("ring-1")
        screen.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(registry.declined).isEmpty()
        registry.answerResult.complete(CallStart.Gone)
        idle()
        assertThat(screen.get().isFinishing).isTrue()
    }

    @Test
    fun `a refused service says so, and the ring goes on`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        registry.answerResult.complete(CallStart.ServiceRefused)
        val screen = launch(answer = true)
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(registry.declined).isEmpty()
    }

    // Scoped check: recreated mid-answer, the new screen waits for the same answer, Decline included, then opens the call
    @Test
    fun `recreated mid-answer, the screen still waits for its answer and opens the call`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val first = launch(answer = true)
        val saved = Bundle()
        first.saveInstanceState(saved).pause().stop().destroy()
        val again = launch(answer = true, saved = saved)
        // Decline while the answer runs: nothing is declined, the screen stays
        again.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertThat(again.get().isFinishing).isFalse()
        assertThat(registry.declined).isEmpty()
        registry.answerResult.complete(CallStart.Started("ring-1"))
        idle()
        assertThat(shadowOf(app).nextStartedActivity.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
        assertThat(again.get().isFinishing).isTrue()
    }

    // Check of a fix: recreated after its answer already made the call (the ring no longer rings), the screen still
    // waits for its answer and opens the call, rather than leaving as if the ring were over
    @Test
    fun `recreated after its answer made the call, the screen opens it`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val first = launch(answer = true)
        val saved = Bundle()
        first.saveInstanceState(saved).pause().stop().destroy()
        registry.slots.value = Slots(active = ring)
        val again = launch(answer = true, saved = saved)
        assertThat(again.get().isFinishing).isFalse()
        registry.answerResult.complete(CallStart.Started("ring-1"))
        idle()
        assertThat(shadowOf(app).nextStartedActivity.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
    }

    // Scoped check: a ring screen opened after the process died (its notification outlived it) ends that notification
    @Test
    fun `Accept on a ring the registry doesn't know ends its notification`() {
        // The microphone granted, so nothing but the unknown ring keeps the answer from being asked
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        registry.slots.value = Slots()
        val screen = launch(answer = true)
        assertThat(registry.unknownRingsCleared).containsExactly("ring-1")
        assertThat(registry.answered).isEmpty()
        assertThat(screen.get().isFinishing).isTrue()
    }

    @Test
    fun `the ring screen of a ring the registry doesn't know ends its notification`() {
        registry.slots.value = Slots()
        val screen = launch(answer = false)
        assertThat(registry.unknownRingsCleared).containsExactly("ring-1")
        assertThat(screen.get().isFinishing).isTrue()
    }

    private fun launch(answer: Boolean, saved: Bundle? = null): ActivityController<IncomingCallActivity> {
        val controller = Robolectric.buildActivity(IncomingCallActivity::class.java, intent(answer))
        // The app's theme in the app; here AppCompat's own
        controller.get().setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
        if (saved == null) controller.setup() else controller.setup(saved)
        idle()
        return controller
    }

    private fun idle() = ShadowLooper.idleMainLooper()

    private fun intent(answer: Boolean): Intent = Intent(app, IncomingCallActivity::class.java)
        .putExtra(IncomingCallActivity.EXTRA_NOTIFICATION_DATA, aCallNotificationData())
        .putExtra(IncomingCallActivity.EXTRA_ANSWER_IMMEDIATELY, answer)
        .also { RingSlot("ring-1", waiting = false, remainingMs = 30_000, deadlineElapsedMs = 9_000, isDm = true).putInto(it) }
}
