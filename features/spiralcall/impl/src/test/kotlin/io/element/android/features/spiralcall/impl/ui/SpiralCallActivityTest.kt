/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.impl.agentcenter.FakeNeighbourLanguages
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.features.spiralcall.impl.registry.ME
import io.element.android.features.spiralcall.impl.registry.ROOM
import io.element.android.features.spiralcall.impl.registry.Registry
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.registry.anId
import io.element.android.features.spiralcall.impl.service.RefusedCallNotification
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.session.OWN_MEMBERSHIP
import io.element.android.features.spiralcall.impl.session.OwnDevicesPage
import io.element.android.features.spiralcall.impl.session.PEER_IDENTITY
import io.element.android.features.spiralcall.impl.session.PEER_MEMBERSHIP
import io.element.android.features.spiralcall.impl.session.RingRefusal
import io.element.android.features.spiralcall.impl.session.RingRefusals
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.features.spiralcall.impl.transport.TransportException
import io.element.android.libraries.androidutils.clipboard.FakeClipboardHelper
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.spiralpush.api.SpiralMainIntentProvider
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

/** The call's screen (K1–K3 § 6.7): the microphone before the start, a start from another chat, a recreation mid-start. */
class SpiralCallActivityTest : RobolectricTest() {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val registry = FakeCallRegistry()

    /** The registry the screens get. */
    private var screensRegistry: CallRegistry = registry
    private var roomsCheck: suspend () -> Boolean = { true }

    @Before
    fun setUp() {
        SpiralCallActivity.bindingsOf = {
            object : SpiralCallActivityBindings {
                override fun inject(activity: SpiralCallActivity) {
                    activity.registry = screensRegistry
                    activity.callStarts = CallStarts(screensRegistry)
                    activity.audio = FakeCallAudio(CallLog())
                    activity.clock = { 0L }
                    activity.appPreferencesStore = InMemoryAppPreferencesStore()
                    activity.featureFlagService = FakeFeatureFlagService()
                    activity.enterpriseService = FakeEnterpriseService()
                    activity.buildMeta = aBuildMeta()
                    activity.members = CallMembers { _, _ -> flowOf(emptyMap()) }
                    activity.refusals = RingRefusals { _, _, _ -> Result.success(Unit) }
                    activity.ownDevices = OwnDevicesPage { sessionId -> devicesUrl?.let { "$it?of=$sessionId" } }
                    activity.noticeRooms = EndNoticeRooms { _, _ -> roomsCheck() }
                    activity.refusedCalls = refusedCalls()
                    activity.languages = FakeCallLanguages()
                    activity.neighbours = FakeNeighbourLanguages()
                    activity.callAgents = FakeSpiralCallAgents()
                    activity.clipboard = FakeClipboardHelper()
                    activity.mainIntents = SpiralMainIntentProvider { sessionId, target -> Intent("main").setData(Uri.parse("app:$sessionId/$target")) }
                }
            }
        }
    }

    private var devicesUrl: String? = "https://account.spiral.test/devices"

    /** Every screen the test opened, each closed at its end. */
    private val screens = mutableListOf<ActivityController<SpiralCallActivity>>()

    private fun buildScreen(intent: Intent) = Robolectric.buildActivity(SpiralCallActivity::class.java, intent).also { screens += it }

    @After
    fun tearDown() {
        // A screen left open waits on the wall clock to say a failure (3 s), and is woken from another thread, in whichever test runs by then.
        // Woken between a test's last idle and Robolectric's reset of the looper, the wake-up is dropped, while Compose's dispatcher, one for
        // the process, still counts on it: no screen after it is ever composed again
        screens.forEach { it.close() }
        idle()
        SpiralCallActivity.liveNoticeTap = null
        SpiralCallActivity.bindingsOf = { error("not set") }
    }

    @Test
    fun `with the microphone granted, the call starts at once under an id the screen minted`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        launch()
        assertThat(registry.started).hasSize(1)
    }

    @Test
    fun `without the microphone nothing starts until it is granted`() {
        val screen = launch()
        assertThat(registry.started).isEmpty()
        assertThat(shadowOf(screen.get()).lastRequestedPermission.requestedPermissions).asList().contains(Manifest.permission.RECORD_AUDIO)
    }

    // Review of K3b: a Call tap in another chat while the screen is up starts that call (it replaces the live one, W7 § 8.4)
    @Test
    fun `a start from another chat while the screen is up starts that call too`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        screen.newIntent(startIntent(room = "!other:spiral.test"))
        idle()
        assertThat(registry.started).hasSize(2)
        assertThat(registry.started.toSet()).hasSize(2)
    }

    // Review of K3b: recreated while its start was under way, the screen finds its call instead of saying «Connecting…» forever
    // Hardening 11 (C): the calls whose end the screen says even before its first frame, and the ones it closes on silently
    @Test
    fun `the screen's own start is a call whose end it says`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        val id = registry.started.single()
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTING), id = id)
        registry.startResults.getValue(id).complete(CallStart.Started(id))
        idle()
        assertThat(screen.get().saysTheEndOf(id)).isTrue()
    }

    @Test
    fun `a refused ring called anyway is placed again in its own room, on a screen opened by the call's id too`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = open("refused")
        registry.put(
            CallSessionState.INITIAL.copy(
                state = CallState.ENDED,
                end = CallEnd.Failed(CallFailure.RING_REFUSED),
                ringRefusal = RingRefusal(UserId("@mira:spiral.test"), insecureDevices = null),
            ),
            id = "refused",
        )
        idle()
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThat(registry.started).hasSize(1)
        assertThat(screen.get().intent.getStringExtra("md.spiral.EXTRA_ROOM_ID")).isEqualTo("!dm:spiral.test")
        assertThat(screen.get().shownCallId).isNull()
        assertThat(screen.get().isFinishing).isFalse()
    }

    // iOS 1.0.5: a refused ring of a minimised call brings its screen back (the registry's showEnd opens it so), after the call has left
    @Test
    fun `opened on a refused ring's end after its call was let go, the screen waits for the person and calls anyway`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val end = CallSessionState.INITIAL.copy(
            state = CallState.ENDED,
            end = CallEnd.Failed(CallFailure.RING_REFUSED),
            ringRefusal = RingRefusal(UserId("@mira:spiral.test"), insecureDevices = null),
        )
        registry.put(end, id = "refused")
        registry.endAndLetGo(end, id = "refused")
        val screen = buildScreen(SpiralCallActivity.openIntent(app, "refused").setFlags(0))
        screen.get().setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
        screen.setup()
        idleFor(10_000)
        assertThat(screen.get().isFinishing).isFalse()
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThat(registry.started).hasSize(1)
    }

    // D9 (operator, 2026-12-21): the notification of a ring refused in the background opens the screen on that end, as showEnd does,
    // and its alert's «Call anyway» places the call again
    @Test
    fun `the refused call's notification opens the screen on its end, which waits for the person and calls anyway`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val end = refusedEnd()
        registry.put(end, id = "refused")
        registry.endAndLetGo(end, id = "refused")
        val tapped = tapOfTheNotification(registry.ended.value.getValue("refused"))

        val screen = openOn(tapped)
        assertThat(screen.get().shownCallId).isEqualTo("refused")
        assertThat(screen.get().saysTheEndOf("refused")).isTrue()
        assertThat(ShadowDialog.getLatestDialog()?.isShowing).isTrue()
        assertThat(screen.get().isFinishing).isFalse()
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThePlainStartOf(screen, media = CallMedia.AUDIO)
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    // Operator, 2026-12-23: whatever starts a call that would end the one the person is in asks first
    @Test
    fun `Call anyway from a notice asks first in a call, and its alert stays until the yes`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", refusedEnd())))
        registry.endedByStart.value = listOf("team")
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThat(registry.started).isEmpty()
        val question = shadowOf(app).nextStartedActivity
        assertThat(question.component?.className).isEqualTo(EndCurrentCallActivity::class.java.name)
        assertThat(question.getStringExtra("md.spiral.EXTRA_ROOM_ID")).isEqualTo("!dm:spiral.test")
        assertThat(screen.get().shownEndNotice).isNotNull()
        assertThat(screen.get().isCallAnywayWaiting).isFalse()
        assertThat(screen.get().isFinishing).isFalse()

        // The yes, as the question sends it
        screen.newIntent(startIntent())
        idle()
        assertThat(registry.started).hasSize(1)
        assertThat(screen.get().shownEndNotice).isNull()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    @Test
    fun `Call anyway on a refused ring's own screen asks first when another call came on meanwhile`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val end = refusedEnd()
        registry.put(end, id = "refused")
        registry.endAndLetGo(end, id = "refused")
        val screen = openOn(tapOfTheNotification(registry.ended.value.getValue("refused")))
        registry.endedByStart.value = listOf("team")
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThat(registry.started).isEmpty()
        assertThat(shadowOf(app).nextStartedActivity.component?.className).isEqualTo(EndCurrentCallActivity::class.java.name)
        assertThat(screen.get().shownCallId).isEqualTo("refused")
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    // D9's review: the alert seen in the app is said; its notification goes
    @Test
    fun `the alert of a refused call's end seen on the screen clears its notification, in memory or from the notice`() {
        val end = refusedEnd()
        registry.put(end, id = "refused")
        registry.endAndLetGo(end, id = "refused")
        val inMemory = openOn(tapOfTheNotification(registry.ended.value.getValue("refused")))
        assertThat(notifications().allNotifications).isEmpty()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(inMemory)

        val lost = openOn(tapOfTheNotification(aSnapshot("lost", refusedEnd())))
        assertThat(lost.get().shownEndNotice).isNotNull()
        assertThat(notifications().allNotifications).isEmpty()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(lost)
    }

    // D9's review (2026-12-21): a quick first tap on «Call anyway» while the account restores is the person's ask; it was
    // ignored with no feedback, so it needed a second
    @Test
    fun `Call anyway tapped while the notice's account restores is busy, and runs once when the check passes`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val check = CompletableDeferred<Boolean>()
        roomsCheck = { check.await() }
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", refusedEnd())))
        assertThat(screen.get().shownEndNotice).isNotNull()
        assertThat(ShadowDialog.getLatestDialog()?.isShowing).isTrue()
        assertThat(screen.get().isCallAnywayWaiting).isFalse()
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThat(registry.started).isEmpty()
        assertThat(screen.get().isCallAnywayWaiting).isTrue()

        check.complete(true)
        idle()
        // Once, as Call in a chat
        assertThePlainStartOf(screen, media = CallMedia.AUDIO)
        assertThat(screen.get().isCallAnywayWaiting).isFalse()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    @Test
    fun `Call anyway tapped during a check that fails starts nothing, and the screen closes`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val check = CompletableDeferred<Boolean>()
        roomsCheck = { check.await() }
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", refusedEnd())))
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()

        check.complete(false)
        idle()
        assertThat(registry.started).isEmpty()
        assertThat(screen.get().isCallAnywayWaiting).isFalse()
        assertThat(screen.get().shownEndNotice).isNull()
        assertThat(screen.get().isFinishing).isTrue()
    }

    @Test
    fun `Close after Call anyway, while the check runs, takes the tap back`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val check = CompletableDeferred<Boolean>()
        roomsCheck = { check.await() }
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", refusedEnd())))
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        screen.get().send(CallScreenEvent.DismissAlert)
        idleFor(1_000)
        assertThat(screen.get().isFinishing).isTrue()

        check.complete(true)
        idle()
        assertThat(registry.started).isEmpty()
        assertThat(screen.get().isFinishing).isTrue()
    }

    @Test
    fun `Call anyway tapped before a rotation, while the check ran, still runs once when it passes`() {
        val (again, check) = rotatedAfterATap()
        assertThat(registry.started).isEmpty()
        assertThat(again.get().isCallAnywayWaiting).isTrue()

        check.complete(true)
        idle()
        assertThat(registry.started).hasSize(1)
        assertThat(registry.startedRooms).containsExactly(RoomId("!dm:spiral.test"))
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(again)
    }

    // A remembered tap never starts a call later by surprise
    @Test
    fun `Call anyway tapped, then the screen left and come back to, starts nothing`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val check = CompletableDeferred<Boolean>()
        roomsCheck = { check.await() }
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", refusedEnd())))
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        screen.pause().stop()
        idle()
        assertThat(screen.get().isCallAnywayWaiting).isFalse()

        check.complete(true)
        idle()
        screen.start().resume()
        idleFor(10_000)
        assertThat(registry.started).isEmpty()
        assertThat(screen.get().isCallAnywayWaiting).isFalse()
        assertThat(screen.get().shownEndNotice).isNotNull()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    // A restore that hangs left «Please wait…» on the button until the person gave up
    @Test
    fun `Call anyway whose check never ends says the call couldn't connect, starts nothing later, and the screen closes`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val check = CompletableDeferred<Boolean>()
        roomsCheck = { check.await() }
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", refusedEnd())))
        screen.get().send(CallScreenEvent.CallAnyway)
        idleFor(NOTICE_TAP_LIMIT.inWholeMilliseconds - 1_000)
        assertThat(screen.get().isCallAnywayWaiting).isTrue()
        assertThat(screen.get().shownStartAlert).isNull()

        idleFor(1_500)
        assertThat(screen.get().isCallAnywayWaiting).isFalse()
        assertThat(screen.get().shownStartAlert).isEqualTo(CallAlert.Failed(CallFailure.COULD_NOT_CONNECT))
        // An answer after all of it is nobody's
        check.complete(true)
        idle()
        assertThat(registry.started).isEmpty()
        screen.get().send(CallScreenEvent.DismissAlert)
        idleFor(1_000)
        assertThat(screen.get().isFinishing).isTrue()
    }

    @Test
    fun `a notice nobody tapped waits for its check however long that takes`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val check = CompletableDeferred<Boolean>()
        roomsCheck = { check.await() }
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", refusedEnd())))
        idleFor(NOTICE_TAP_LIMIT.inWholeMilliseconds * 3)
        assertThat(screen.get().shownStartAlert).isNull()
        assertThat(screen.get().shownEndNotice).isNotNull()

        check.complete(true)
        idle()
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThePlainStartOf(screen, media = CallMedia.AUDIO)
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    // Android 7 to 8.1 save the state before the stop that drops the tap
    @Test
    fun `Call anyway tapped, then the screen left and made again in the same process, starts nothing where the state is saved before the stop`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val check = CompletableDeferred<Boolean>()
        roomsCheck = { check.await() }
        val tapped = tapOfTheNotification(aSnapshot("refused", refusedEnd()))
        val screen = openOn(tapped)
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        val saved = Bundle()
        screen.pause().saveInstanceState(saved).stop().destroy()
        val again = buildScreen(tapped)
        again.get().setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
        again.setup(saved)
        idle()
        assertThat(again.get().isCallAnywayWaiting).isFalse()

        check.complete(true)
        idle()
        assertThat(registry.started).isEmpty()
        assertThat(again.get().shownEndNotice).isNotNull()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(again)
    }

    @Test
    fun `Call anyway tapped before the process died starts nothing in the new one`() {
        val (again, check) = rotatedAfterATap(isNewProcess = true)
        assertThat(again.get().isCallAnywayWaiting).isFalse()

        check.complete(true)
        idle()
        assertThat(registry.started).isEmpty()
        assertThat(again.get().shownEndNotice).isNotNull()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(again)
    }

    /**
     * «Call anyway» tapped on the notice while its check runs, then the screen made again from its saved state, as Android 9+ does: a
     * rotation stops it as a configuration change and saves it after the stop; [isNewProcess], the process dies right after, and the
     * state comes back to a new one.
     */
    private fun rotatedAfterATap(isNewProcess: Boolean = false): Pair<ActivityController<SpiralCallActivity>, CompletableDeferred<Boolean>> {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val check = CompletableDeferred<Boolean>()
        roomsCheck = { check.await() }
        val tapped = tapOfTheNotification(aSnapshot("refused", refusedEnd()))
        val screen = openOn(tapped)
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        val saved = Bundle()
        screen.pause()
        ReflectionHelpers.setField(screen.get(), "mChangingConfigurations", true)
        screen.stop().saveInstanceState(saved).destroy()
        if (isNewProcess) SpiralCallActivity.liveNoticeTap = null
        val again = buildScreen(tapped)
        again.get().setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
        again.setup(saved)
        idle()
        return again to check
    }

    // D9's review: the notice's own path through the prompt guard. Android answers a second permission request at once, empty, so
    // a prompt already up is never asked again; its answer starts the newest Call
    @Test
    fun `Call anyway from the notice while its microphone prompt is up asks nothing again`() {
        val tapped = tapOfTheNotification(aSnapshot("refused", refusedEnd()))
        val screen = openOn(tapped)
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        val prompt = shadowOf(screen.get()).lastRequestedPermission
        assertThat(prompt.requestedPermissions).asList().containsExactly(Manifest.permission.RECORD_AUDIO)

        // The notification tapped again while the prompt is up: its alert, and Call anyway once more
        screen.newIntent(tapped)
        idleFor(10_000)
        assertThat(screen.get().shownEndNotice).isNotNull()
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isSameInstanceAs(prompt)
        assertThat(registry.started).isEmpty()

        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        answerThePrompt(screen, granted = true)
        assertThat(registry.started).hasSize(1)
        assertThat(registry.startedRooms).containsExactly(RoomId("!dm:spiral.test"))
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    @Test
    fun `a notice screen recreated starts nothing and shows its alert again`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val tapped = tapOfTheNotification(aSnapshot("refused", refusedEnd()))
        val screen = openOn(tapped)
        val saved = Bundle()
        screen.saveInstanceState(saved).pause().stop().destroy()
        val again = buildScreen(tapped)
        again.get().setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
        again.setup(saved)
        idleFor(10_000)
        assertThat(registry.started).isEmpty()
        assertThat(again.get().shownEndNotice).isNotNull()
        assertThat(again.get().isFinishing).isFalse()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(again)
    }

    // D9, the coordinator's review: after the process died the registry has no end; the notification carries it whole, and «Call
    // anyway» is a fresh call to that room through the normal start (the ring-or-join rule, and the SDK's refusal again if it still holds)
    @Test
    fun `after the process died, the notification's own end shows its alert, and Call anyway starts a fresh call to its room`() {
        // A video call's start asks for the camera too
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        val tapped = tapOfTheNotification(aSnapshot("refused", refusedEnd()), media = CallMedia.VIDEO)

        val screen = openOn(tapped)
        assertThat(screen.get().shownEndNotice?.alert).isEqualTo(CallAlert.RingRefused(CallAlert.RingRefused.Reason.THEIR_DEVICE, "Mira"))
        assertThat(ShadowDialog.getLatestDialog()?.isShowing).isTrue()
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(registry.started).isEmpty()

        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThePlainStartOf(screen, media = CallMedia.VIDEO)
        assertThat(screen.get().shownEndNotice).isNull()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    @Test
    fun `an end pushed out of the registry by later ends shows its alert from the notification too`() {
        val later = refusedEnd()
        registry.put(later, id = "later")
        registry.endAndLetGo(later, id = "later")
        val keys = CallSessionState.INITIAL.copy(state = CallState.ENDED, end = CallEnd.Failed(CallFailure.RING_KEYS_NOT_SHARED))
        val tapped = tapOfTheNotification(aSnapshot("evicted", keys))

        val screen = openOn(tapped)
        assertThat(screen.get().shownEndNotice?.alert).isEqualTo(CallAlert.Failed(CallFailure.RING_KEYS_NOT_SHARED))
        // The keys' alert waits for OK, as in front: it doesn't close by itself
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(ShadowDialog.getLatestDialog()?.isShowing).isTrue()
        assertThat(registry.started).isEmpty()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    @Test
    fun `a notification of a signed-out account, or of a room it no longer knows, opens nothing and starts nothing`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        roomsCheck = { false }
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", refusedEnd())))
        assertThat(screen.get().shownEndNotice).isNull()
        assertThat(screen.get().isFinishing).isTrue()
        assertThat(registry.started).isEmpty()
    }

    @Test
    fun `extras the notification never writes open nothing and start nothing`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val good = tapOfTheNotification(aSnapshot("refused", refusedEnd()))
        val broken = listOf(
            Intent(good).putExtra("md.spiral.EXTRA_ROOM_ID", "not a room"),
            Intent(good).putExtra("md.spiral.EXTRA_SESSION_ID", "mira"),
            Intent(good).putExtra("md.spiral.EXTRA_END_REASON", "SOMETHING_ELSE"),
            Intent(good).putExtra("md.spiral.EXTRA_MEDIA", "HOLOGRAM"),
            Intent(good).putExtra("md.spiral.EXTRA_END_NAME", "x".repeat(10_000)),
            Intent(good).apply { removeExtra("md.spiral.EXTRA_END_TITLE") },
        )
        broken.forEach { intent ->
            val screen = openOn(intent)
            assertThat(screen.get().shownEndNotice).isNull()
            assertThat(screen.get().isFinishing).isTrue()
        }
        assertThat(registry.started).isEmpty()
    }

    @Test
    fun `one's own device from the notification offers no call`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val own = CallSessionState.INITIAL.copy(
            state = CallState.ENDED,
            end = CallEnd.Failed(CallFailure.RING_REFUSED),
            ringRefusal = RingRefusal(UserId("@me:spiral.test"), insecureDevices = listOf(DeviceId("TABLET"))),
        )
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", own)))
        assertThat((screen.get().shownEndNotice?.alert as CallAlert.RingRefused).reason).isEqualTo(CallAlert.RingRefused.Reason.OWN_DEVICE)
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThat(registry.started).isEmpty()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    @Test
    fun `one's own device leads to the devices of the call's account, over the alert, and calls nobody`() {
        val own = CallSessionState.INITIAL.copy(
            state = CallState.ENDED,
            end = CallEnd.Failed(CallFailure.RING_REFUSED),
            ringRefusal = RingRefusal(UserId("@me:spiral.test"), insecureDevices = listOf(DeviceId("TABLET"))),
        )
        val screen = openOn(tapOfTheNotification(aSnapshot("refused", own)))
        // Offline: said, and nothing opens
        devicesUrl = null
        screen.get().openDevices(isDark = false)
        idle()
        assertThat(shadowOf(app).nextStartedActivity).isNull()
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(app.getString(CommonStrings.error_unknown))

        devicesUrl = "https://account.spiral.test/devices"
        screen.get().openDevices(isDark = false)
        idle()
        assertThat(shadowOf(app).nextStartedActivity.dataString).isEqualTo("https://account.spiral.test/devices?of=@me:spiral.test")
        assertThat(screen.get().shownEndNotice).isNotNull()
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(registry.started).isEmpty()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    /** «Call anyway» placed the call as Call in a chat does: one start, in the call's room, on an ordinary start intent. */
    private fun assertThePlainStartOf(screen: ActivityController<SpiralCallActivity>, media: CallMedia) {
        assertThat(registry.started).hasSize(1)
        assertThat(registry.startedRooms).containsExactly(RoomId("!dm:spiral.test"))
        val intent = screen.get().intent
        assertThat(intent.getStringExtra("md.spiral.EXTRA_SESSION_ID")).isEqualTo("@me:spiral.test")
        assertThat(intent.getStringExtra("md.spiral.EXTRA_MEDIA")).isEqualTo(media.name)
        assertThat(intent.hasExtra("md.spiral.EXTRA_CALL_ID")).isFalse()
        assertThat(intent.hasExtra("md.spiral.EXTRA_END_REASON")).isFalse()
        assertThat(screen.get().shownCallId).isNull()
    }

    private fun notifications() = shadowOf(app.getSystemService(NotificationManager::class.java))

    private fun refusedCalls() = RefusedCallNotification(app, NotificationManagerCompat.from(app), CallMembers { _, _ -> flowOf(emptyMap()) }) { "MESSAGES" }

    private fun refusedEnd() = CallSessionState.INITIAL.copy(
        state = CallState.ENDED,
        end = CallEnd.Failed(CallFailure.RING_REFUSED),
        ringRefusal = RingRefusal(UserId("@mira:spiral.test"), insecureDevices = listOf(DeviceId("PHONE"))),
    )

    private fun aSnapshot(id: String, state: CallSessionState, media: CallMedia = CallMedia.AUDIO) =
        CallSnapshot(id, SessionId("@me:spiral.test"), RoomId("!dm:spiral.test"), "Mira", null, media, CallScope.DIRECT, true, state)

    /** What a tap on the refused call's notification starts, as the notification builds it. */
    private fun tapOfTheNotification(call: CallSnapshot, media: CallMedia = call.media): Intent {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.getSystemService(NotificationManager::class.java).cancelAll()
        runBlocking { refusedCalls().show(call.copy(media = media)) }
        return Intent(shadowOf(notifications().allNotifications.single().contentIntent).savedIntent).setFlags(0)
    }

    private fun openOn(intent: Intent): ActivityController<SpiralCallActivity> {
        val screen = buildScreen(intent)
        screen.get().setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
        screen.setup()
        idleFor(10_000)
        return screen
    }

    @Test
    fun `opened on a call just answered, the screen says its end, opened by the bar or the notification not`() {
        assertThat(open("answered").get().saysTheEndOf("answered")).isTrue()
        assertThat(open("followed", followsCall = true).get().saysTheEndOf("followed")).isFalse()
        val screen = open("a", followsCall = true)
        screen.newIntent(SpiralCallActivity.openIntent(app, "a").setFlags(0))
        idle()
        assertThat(screen.get().saysTheEndOf("a")).isTrue()
    }

    @Test
    fun `recreated mid-start, the screen finds the call its start made`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        val id = registry.started.single()
        val again = recreate(screen)
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTING), id = id)
        registry.startResults.getValue(id).complete(CallStart.Started(id))
        idle()
        // Not started twice, and still showing its call
        assertThat(registry.started).hasSize(1)
        assertThat(again.get().isFinishing).isFalse()
    }

    @Test
    fun `recreated mid-start, a start that came to nothing leaves`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        val again = recreate(screen)
        registry.startResults.getValue(registry.started.single()).complete(CallStart.Gone)
        idle()
        assertThat(again.get().isFinishing).isTrue()
    }

    @Test
    fun `recreated after its start was over, with no call in its room, the screen leaves`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        registry.outcomes.clear()
        assertThat(recreate(screen).get().isFinishing).isTrue()
    }

    // Check of a fix: a double tap's start joins the first under the first's id; recreated before its outcome, the
    // screen waits for that start, however long the registry's start takes, and shows its call
    @Test
    fun `a double tap, then a recreation before the outcome, still shows the call`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        val first = registry.started.single()
        screen.newIntent(startIntent())
        idle()
        assertThat(registry.started).hasSize(2)
        val again = recreate(screen)
        ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.SECONDS)
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTING), id = first)
        registry.startResults.getValue(first).complete(CallStart.Started(first))
        ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.SECONDS)
        assertThat(again.get().isFinishing).isFalse()
        assertThat(again.get().shownCallId).isEqualTo(first)
        assertThat(registry.started).hasSize(2)
    }

    // A call that is on (an answer, the bar) takes the screen from a start under way: the start's outcome doesn't close it
    @Test
    fun `a call opened over a start under way keeps the screen`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTING), id = "answered")
        screen.newIntent(SpiralCallActivity.openIntent(app, "answered").setFlags(0))
        idle()
        val started = registry.started.single()
        // Given up in the registry, and the call that is on is the latest ask, so nothing replaces it unseen
        assertThat(registry.abandoned).containsExactly(started)
        assertThat(registry.opened).containsExactly("answered")
        registry.startResults.getValue(started).complete(CallStart.Gone)
        idle()
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(screen.get().shownCallId).isEqualTo("answered")
    }

    // Scoped check: a start from another chat supersedes the first: its outcome never reaches the screen
    @Test
    fun `a superseded start's outcome doesn't touch the screen`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        val first = registry.started.single()
        screen.newIntent(startIntent(room = "!other:spiral.test"))
        idle()
        // Left in the registry too, so it never registers unseen
        assertThat(registry.abandoned).containsExactly(first)
        registry.startResults.getValue(first).complete(CallStart.Gone)
        idle()
        assertThat(screen.get().isFinishing).isFalse()
        val second = registry.started.last()
        registry.startResults.getValue(second).complete(CallStart.ServiceRefused)
        idle()
        assertThat(screen.get().shownStartAlert).isEqualTo(CallAlert.Failed(CallFailure.COULD_NOT_CONNECT))
    }

    // Check of a fix: a screen showing why its start failed waits for no start once recreated, even when the
    // registry no longer knows that start; and an outcome that landed during the recreation is shown
    @Test
    fun `a start alert stays through a recreation, whatever the registry remembers`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        registry.startResults.getValue(registry.started.single()).complete(CallStart.ServiceRefused)
        idle()
        registry.outcomes.clear()
        val again = recreate(screen)
        ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.SECONDS)
        assertThat(again.get().isFinishing).isFalse()
        assertThat(again.get().shownStartAlert).isEqualTo(CallAlert.Failed(CallFailure.COULD_NOT_CONNECT))
    }

    @Test
    fun `an outcome that lands while the screen is recreated is shown by the new screen`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        val saved = Bundle()
        screen.saveInstanceState(saved).pause().stop().destroy()
        registry.startResults.getValue(registry.started.single()).complete(CallStart.PhoneCallActive)
        idle()
        assertThat(launch(saved).get().shownStartAlert).isEqualTo(CallAlert.PhoneCallActive)
    }

    // Check of a fix: the answer to a permission prompt, once a call that is on took the screen, starts nothing
    @Test
    fun `a microphone refused after a call took the screen says nothing`() {
        val screen = launch()
        screen.newIntent(SpiralCallActivity.openIntent(app, "answered").setFlags(0))
        idle()
        answerThePrompt(screen, granted = false)
        assertThat(screen.get().shownStartAlert).isNull()
        assertThat(screen.get().shownCallId).isEqualTo("answered")
    }

    @Test
    fun `a microphone granted after a call took the screen starts nothing`() {
        val screen = launch()
        screen.newIntent(SpiralCallActivity.openIntent(app, "answered").setFlags(0))
        idle()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        answerThePrompt(screen, granted = true)
        assertThat(registry.started).isEmpty()
        assertThat(screen.get().shownCallId).isEqualTo("answered")
    }

    // Check of a fix: End while connecting gives the start up in the registry, not only the screen
    @Test
    fun `End while the call still starts gives its start up`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        val started = registry.started.single()
        screen.get().send(CallScreenEvent.HangUp)
        idle()
        assertThat(registry.abandoned).containsExactly(started)
        assertThat(screen.get().isFinishing).isTrue()
    }

    // Check of a fix: a Call from another chat while the prompt is up asks nothing again; the prompt's answer
    // starts that newest Call
    @Test
    fun `a Call while the microphone prompt is up retargets that prompt`() {
        val screen = launch()
        val prompt = shadowOf(screen.get()).lastRequestedPermission
        screen.newIntent(startIntent(room = "!other:spiral.test"))
        idle()
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isSameInstanceAs(prompt)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        answerThePrompt(screen, granted = true)
        assertThat(registry.startedRooms).containsExactly(RoomId("!other:spiral.test"))
        assertThat(screen.get().shownStartAlert).isNull()
    }

    // Check of a fix: a video Call taking over an audio Call's prompt still asks for the camera, next
    @Test
    fun `a video Call over an audio Call's prompt asks for the camera next`() {
        val screen = launch()
        val prompt = shadowOf(screen.get()).lastRequestedPermission
        screen.newIntent(startIntent(room = "!other:spiral.test", media = CallMedia.VIDEO))
        idle()
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isSameInstanceAs(prompt)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        answerThePrompt(screen, granted = true)
        assertThat(shadowOf(screen.get()).lastRequestedPermission.requestedPermissions).asList().containsExactly(Manifest.permission.CAMERA)
        assertThat(registry.started).isEmpty()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        answerThePrompt(screen, granted = true)
        assertThat(registry.startedRooms).containsExactly(RoomId("!other:spiral.test"))
    }

    // Check of a fix: a prompt on screen is asked once, whoever its answer belongs to meanwhile
    @Test
    fun `a Call after an open, while the prompt is still up, asks nothing again and takes the prompt's answer`() {
        val screen = launch()
        val prompt = shadowOf(screen.get()).lastRequestedPermission
        screen.newIntent(SpiralCallActivity.openIntent(app, "answered").setFlags(0))
        screen.newIntent(startIntent(room = "!other:spiral.test"))
        idle()
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isSameInstanceAs(prompt)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        answerThePrompt(screen, granted = true)
        assertThat(registry.startedRooms).containsExactly(RoomId("!other:spiral.test"))
    }

    @Test
    fun `a microphone refused for the screen's own start says so`() {
        val screen = launch()
        answerThePrompt(screen, granted = false)
        assertThat(screen.get().shownStartAlert).isEqualTo(CallAlert.MicrophoneDenied)
    }

    @Test
    fun `why a start failed is said again after a recreation`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val screen = launch()
        registry.startResults.getValue(registry.started.single()).complete(CallStart.PhoneCallActive)
        idle()
        assertThat(screen.get().shownStartAlert).isEqualTo(CallAlert.PhoneCallActive)
        assertThat(recreate(screen).get().shownStartAlert).isEqualTo(CallAlert.PhoneCallActive)
    }

    // region Two calls (K3-8): which call the screen shows

    @Test
    fun `a swap brings the active call to the screen`() {
        val screen = open("a")
        registry.add("b", "Marta", CallSessionState.INITIAL.copy(state = CallState.CONNECTED))
        registry.slots.value = Slots(active = ref("b"), held = ref("a"))
        idle()
        assertThat(screen.get().shownCallId).isEqualTo("b")
    }

    @Test
    fun `with TalkBack on the shown call's stage holds still, and lets go on a swap and on leaving`() {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        val screen = open("a")
        assertThat(registry.stageHolds).containsExactly("a:true")

        registry.add("b", "Marta", CallSessionState.INITIAL.copy(state = CallState.CONNECTED))
        registry.slots.value = Slots(active = ref("b"), held = ref("a"))
        idle()
        assertThat(registry.stageHolds).containsExactly("a:true", "a:false", "b:true").inOrder()

        screen.get().finish()
        screen.pause().stop().destroy()
        idle()
        assertThat(registry.stageHolds.last()).isEqualTo("b:false")
    }

    // W8 § 7.4: the capsule tells a person who sees it, and what comes meanwhile isn't told late
    @Test
    fun `the call's capsule is seen while its screen is, not in the window, under a ring or behind the app`() {
        val screen = open("a")
        assertThat(registry.translations).containsExactly("a: capsule seen")
        screen.get().onPictureInPictureModeChanged(true, Configuration())
        idle()
        assertThat(registry.translations.last()).isEqualTo("a: capsule unseen")
        screen.get().onPictureInPictureModeChanged(false, Configuration())
        idle()
        assertThat(registry.translations.last()).isEqualTo("a: capsule seen")
        registry.waitingRing.value = WaitingRing("ring", "Marta", null, isVideo = false)
        idle()
        assertThat(registry.translations.last()).isEqualTo("a: capsule unseen")
        registry.waitingRing.value = null
        idle()
        assertThat(registry.translations.last()).isEqualTo("a: capsule seen")

        screen.pause().stop()
        assertThat(registry.translations.last()).isEqualTo("a: capsule unseen")
        screen.destroy()
        idle()
    }

    @Test
    fun `a stop for a recreation leaves the capsule as it is, the same screen comes back`() {
        val screen = open("a")
        ReflectionHelpers.setField(screen.get(), "mChangingConfigurations", true)
        screen.pause().stop().destroy()
        idle()
        assertThat(registry.translations).containsExactly("a: capsule seen")
    }

    @Test
    fun `without TalkBack no stage is held`() {
        open("a")
        registry.add("b", "Marta", CallSessionState.INITIAL.copy(state = CallState.CONNECTED))
        registry.slots.value = Slots(active = ref("b"), held = ref("a"))
        idle()
        assertThat(registry.stageHolds).isEmpty()
    }

    @Test
    fun `the shown call's end said, the held call resumed by itself takes the screen instead of closing it`() {
        val screen = open("a")
        registry.add("b", "Marta", CallSessionState.INITIAL.copy(state = CallState.CONNECTED))
        registry.slots.value = Slots(active = ref("a"), held = ref("b"))
        idle()
        assertThat(screen.get().shownCallId).isEqualTo("a")
        // A ends and says so; B is promoted
        registry.calls.value += "a" to registry.calls.value.getValue("a").copy(state = ended())
        registry.slots.value = Slots(active = ref("b"), ending = setOf("a"))
        idleFor(2_000)
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(screen.get().shownCallId).isEqualTo("b")
    }

    @Test
    fun `the shown call's end said with no other call on, the screen leaves`() {
        val screen = open("a")
        registry.calls.value += "a" to registry.calls.value.getValue("a").copy(state = ended())
        registry.slots.value = Slots(ending = setOf("a"))
        idleFor(2_000)
        assertThat(screen.get().isFinishing).isTrue()
    }

    @Test
    fun `Accept on the banner answers from the screen and shows the answered call`() {
        val screen = open("a")
        registry.answerResult = { id ->
            registry.add(id, "Marta", CallSessionState.INITIAL.copy(state = CallState.CONNECTING))
            registry.slots.value = Slots(active = ref(id), held = ref("a"))
            CallStart.Started(id)
        }
        registry.waitingRing.value = WaitingRing("ring", "Marta", null, isVideo = false)
        idle()
        screen.get().send(CallScreenEvent.AnswerWaiting)
        idle()
        assertThat(registry.answered).containsExactly("ring")
        assertThat(screen.get().shownCallId).isEqualTo("ring")
    }

    // K3c review L9: an alert over the screen hides a ring's banner, so the ring is its notification meanwhile
    @Test
    fun `an alert over the screen makes a waiting ring its notification`() {
        val screen = open("a")
        assertThat(registry.isCallScreenShown).isTrue()
        screen.get().send(CallScreenEvent.ToggleCamera)
        screen.get().send(CallScreenEvent.CameraPermission(isGranted = false))
        idle()
        assertThat(registry.isCallScreenShown).isFalse()
        screen.get().send(CallScreenEvent.DismissAlert)
        idle()
        assertThat(registry.isCallScreenShown).isTrue()
    }

    // K3c review L8: the held call opened by its id stays on the screen while the registry swaps it in
    @Test
    fun `the held call opened by its id keeps the screen`() {
        val screen = open("a")
        registry.add("b", "Marta", CallSessionState.INITIAL.copy(state = CallState.CONNECTED))
        registry.slots.value = Slots(active = ref("b"), held = ref("a"))
        idle()
        assertThat(screen.get().shownCallId).isEqualTo("b")
        screen.newIntent(SpiralCallActivity.openIntent(app, "a").setFlags(0))
        idle()
        assertThat(registry.opened).contains("a")
        assertThat(screen.get().shownCallId).isEqualTo("a")
        // The registry swaps it in
        registry.slots.value = Slots(active = ref("a"), held = ref("b"))
        idle()
        assertThat(screen.get().shownCallId).isEqualTo("a")
    }

    @Test
    fun `the registry knows when the call screen is in front`() {
        val screen = open("a")
        assertThat(registry.isCallScreenShown).isTrue()
        screen.pause()
        assertThat(registry.isCallScreenShown).isFalse()
    }

    // region Picture-in-picture (K3-7)

    // What it draws of them is in VoicePlacesTest: nothing is laid out here
    @Test
    fun `the screen has the voices of the call it shows, and of the one it swaps to`() {
        open("a")
        assertThat(registry.voicesGiven).containsExactly("a")
        registry.add("b", "Bohdan", CallSessionState.INITIAL.copy(state = CallState.CONNECTED))
        registry.slots.value = Slots(active = ref("b"), held = ref("a"))
        idle()
        assertThat(registry.voicesGiven).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `the screen tells Android what PiP is for the call it shows, and a voice call doesn't go there`() {
        val screen = open("a")
        val spec = screen.get().pipSpec
        assertThat(spec?.callId).isEqualTo("a")
        assertThat(spec?.isAllowed).isFalse()
    }

    @Test
    fun `closing the PiP window doesn't hang up`() {
        val screen = open("a")
        screen.get().onPictureInPictureModeChanged(true, Configuration(screen.get().resources.configuration))
        idle()
        screen.pause().stop().destroy()
        // Left with nothing queued: the main thread's frames are shared by the tests that come after
        idle()
        assertThat(registry.hungUp).isEmpty()
    }

    // endregion

    // region Seen and minimised (`call-pip-and-camera-both-apps.md`)

    @Test
    fun `the screen says when the call can be seen, and when it can't, stopped by a locked screen or a closed window`() {
        val screen = open("a")
        assertThat(registry.seen.last()).isTrue()

        screen.pause().stop()
        assertThat(registry.seen.last()).isFalse()

        screen.start().resume()
        assertThat(registry.seen.last()).isTrue()
        leave(screen)
    }

    @Test
    fun `the screen says when it shows as the floating window, and a closed window ends it`() {
        val screen = open("a")
        assertThat(registry.isCallScreenInWindow.value).isFalse()

        screen.get().onPictureInPictureModeChanged(true, Configuration())
        assertThat(registry.isCallScreenInWindow.value).isTrue()
        // Back to full screen
        screen.get().onPictureInPictureModeChanged(false, Configuration())
        assertThat(registry.isCallScreenInWindow.value).isFalse()

        screen.get().onPictureInPictureModeChanged(true, Configuration())
        // The window closed with its ✕ stops the screen with no change of mode
        screen.pause().stop()
        assertThat(registry.isCallScreenInWindow.value).isFalse()
        screen.destroy()
        idle()
    }

    @Test
    fun `a screen started while in the floating window says so, with no change of mode`() {
        val screen = open("a")
        screen.pause().stop()
        assertThat(registry.isCallScreenInWindow.value).isFalse()
        // As a screen made again while the call floats (a font size or a language changed) starts
        ReflectionHelpers.setField(shadowOf(screen.get()), "isInPictureInPictureMode", true)
        screen.start()
        assertThat(registry.isCallScreenInWindow.value).isTrue()
        ReflectionHelpers.setField(shadowOf(screen.get()), "isInPictureInPictureMode", false)
        screen.stop().destroy()
        idle()
    }

    @Test
    fun `a stop for a recreation keeps the floating window`() {
        val screen = open("a")
        screen.get().onPictureInPictureModeChanged(true, Configuration())
        ReflectionHelpers.setField(screen.get(), "mChangingConfigurations", true)
        screen.pause().stop()
        assertThat(registry.isCallScreenInWindow.value).isTrue()
        ReflectionHelpers.setField(screen.get(), "mChangingConfigurations", false)
        screen.destroy()
        idle()
    }

    @Test
    fun `a stop for a recreation is not a moment nobody sees the call`() {
        val screen = open("a")
        // As Android marks a screen it stops to make again (a rotation the manifest doesn't take, a theme change)
        ReflectionHelpers.setField(screen.get(), "mChangingConfigurations", true)
        screen.pause().stop()
        assertThat(registry.seen).doesNotContain(false)
        ReflectionHelpers.setField(screen.get(), "mChangingConfigurations", false)
        screen.destroy()
        idle()
    }

    @Test
    fun `Back on an audio call minimises to the bar, never hanging up`() {
        val screen = open("a")
        screen.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertThat(screen.get().isFinishing).isTrue()
        assertThat(registry.hungUp).isEmpty()
        leave(screen)
    }

    // Hardening before the 1.0.1 tester build: `finish()` reaches onStop a few hundred ms late, and a ring refused meanwhile was
    // taken as seen on the screen being closed, so its end was silent
    @Test
    fun `minimised to the bar, the registry hears at once that nobody sees the call, and the late stop isn't counted again`() {
        val screen = open("a")
        assertThat(registry.seen).containsExactly(true)
        screen.get().onBackPressedDispatcher.onBackPressed()
        // Before the screen's stop
        assertThat(registry.seen).containsExactly(true, false).inOrder()

        screen.pause().stop()
        assertThat(registry.seen).containsExactly(true, false).inOrder()
        screen.destroy()
        idle()
    }

    // The Agent Center names the limit's page: the way there keeps the call
    @Test
    fun `my limit opens in the app of the call's account, the audio call minimised to its bar and never hung up`() {
        val screen = open("a")
        screen.get().openInApp(SpiralTarget.AgentLimit("mine"))
        val started = shadowOf(app).nextStartedActivity
        assertThat(started.dataString).isEqualTo("app:@me:spiral.test/AgentLimit(id=mine)")
        assertThat(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
        assertThat(screen.get().isFinishing).isTrue()
        assertThat(registry.seen).containsExactly(true, false).inOrder()
        assertThat(registry.hungUp).isEmpty()
        screen.pause().stop().destroy()
        idle()
    }

    @Test
    fun `my limit opens in the app under a live video call's floating window`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        val screen = open("a")
        ReflectionHelpers.setField(screen.get(), "pipSpec", PipSpec(isAllowed = true, callId = "a", isMuted = false, stage = null))
        screen.get().openInApp(SpiralTarget.AgentLimit("mine"))
        assertThat(shadowOf(app).nextStartedActivity.action).isEqualTo("main")
        assertThat(screen.get().isInPictureInPictureMode).isTrue()
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(registry.hungUp).isEmpty()
        leave(screen)
    }

    // The app's page would wait behind the keyguard, the person on the lock screen with nothing said
    @Test
    fun `on a locked phone the keyguard goes first, and the call's screen is left for the app only once it is gone`() {
        val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val screen = open("a")
        screen.get().openInApp(SpiralTarget.AgentLimit("mine"))
        idle()
        assertThat(shadowOf(app).nextStartedActivity).isNull()
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(registry.seen).containsExactly(true)

        // Unlocked: the shadow answers the ask that waits
        keyguard.setKeyguardLocked(false)
        idle()
        assertThat(shadowOf(app).nextStartedActivity.action).isEqualTo("main")
        assertThat(screen.get().isFinishing).isTrue()
        assertThat(registry.hungUp).isEmpty()
        screen.pause().stop().destroy()
        idle()
    }

    // A video call answered on the lock screen by somebody whose camera was never asked for
    @Test
    fun `a video call's camera, never asked for, is asked for as the phone is unlocked, and only then`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTED, didDowngradeToAudio = true), id = "a")
        registry.slots.value = Slots(active = ref("a"))
        val screen = openOn(SpiralCallActivity.openIntent(app, "a"))
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isNull()

        keyguard.setKeyguardLocked(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        idle()
        assertThat(shadowOf(screen.get()).lastRequestedPermission.requestedPermissions).asList().containsExactly(Manifest.permission.CAMERA)
        leave(screen)
    }

    // Seen on Android 17 (the staging walk, 2026-12-24): System UI tells of the unlock under a uid of its own, so a receiver that isn't
    // exported never heard of it, the question never came and the call's screen stayed over the lock screen for good
    @Test
    fun `the unlock is listened for from System UI, not only from the system itself`() {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        val screen = open("a")
        val unlock = shadowOf(app).registeredReceivers.single { it.intentFilter.hasAction(Intent.ACTION_USER_PRESENT) }
        assertThat(unlock.flags and ContextCompat.RECEIVER_EXPORTED).isEqualTo(ContextCompat.RECEIVER_EXPORTED)
        leave(screen)
    }

    @Test
    fun `a video call's camera refused in an earlier call isn't asked for by itself`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, true)
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTED, didDowngradeToAudio = true), id = "a")
        registry.slots.value = Slots(active = ref("a"))
        val screen = openOn(SpiralCallActivity.openIntent(app, "a"))
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isNull()
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    // Seen on the staging walk, 2026-12-24. The app's own registry and session here: by them the answer reaches the new screen
    @Test
    fun `a call whose camera was refused, its screen opened anew from the bar, neither asks for the camera nor says it is off`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val calls = Registry(this)
        calls.sessions.setCamera = { throw TransportException.CameraUnavailable("not allowed") }
        screensRegistry = calls.registry
        val starting = async { calls.registry.start(anId(), ME, ROOM, CallMedia.VIDEO) }
        runCurrent()
        val id = (starting.await() as CallStart.Started).id
        advanceTimeBy(1_000)
        calls.sessions.rtcs.getValue(id).send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
        calls.sessions.transports.getValue(id).apply {
            participants = listOf(TransportParticipant(PEER_IDENTITY))
            send(TransportEvent.Changed)
        }
        advanceTimeBy(1_000)
        assertThat(calls.registry.calls.value.getValue(id).state.state).isEqualTo(CallState.CONNECTED)

        val first = openOn(SpiralCallActivity.openIntent(app, id, followsCall = true))
        assertThat(shadowOf(first.get()).lastRequestedPermission.requestedPermissions).asList().containsExactly(Manifest.permission.CAMERA)
        answerThePrompt(first, granted = false)
        // Whoever has just said no is told nothing (one rule with iPhone, 2026-12-28)
        assertThat(ShadowDialog.getLatestDialog()).isNull()
        runCurrent()
        leave(first)

        // Refused twice, Android no longer says that it was refused (the shadow's answer): only the call knows
        val again = openOn(SpiralCallActivity.openIntent(app, id, followsCall = true))
        assertThat(again.get().shownCallId).isEqualTo(id)
        assertThat(shadowOf(again.get()).lastRequestedPermission).isNull()
        assertThat(ShadowDialog.getLatestDialog()).isNull()
        leave(again)
    }

    // Seen on the staging walk, 2026-12-24: the row's tap was a start, whose camera question outlived the call and then rang the other side
    @Test
    fun `a call asked for in the room of the one that is on is a return to it, which asks for nothing and starts nothing`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTED), id = "a")
        registry.slots.value = Slots(active = ref("a"))
        val back = CallStarts(registry).intent(app, SessionId("@me:spiral.test"), RoomId("!dm:spiral.test"), CallMedia.VIDEO)
        val screen = openOn(back)
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isNull()
        assertThat(screen.get().shownCallId).isEqualTo("a")
        assertThat(registry.opened).containsExactly("a")

        // From the small window or behind another app the same screen comes back
        screen.newIntent(back)
        idle()
        assertThat(shadowOf(screen.get()).lastRequestedPermission).isNull()
        leave(screen)

        // Over by the time its screen shows: it closes, and rings nobody
        registry.endAndLetGo(ended(), id = "a")
        val late = openOn(back)
        assertThat(late.get().isFinishing).isTrue()
        assertThat(shadowOf(late.get()).lastRequestedPermission).isNull()
        assertThat(registry.started).isEmpty()
    }

    @Test
    fun `an unlock taken back leaves the person on the call's screen, and unlocking later opens nothing by itself`() {
        val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val screen = open("a")
        screen.get().openInApp(SpiralTarget.AgentLimit("mine"))
        // The person goes back from the PIN: Android's ask ends so
        keyguard.setKeyguardLocked(true)
        idle()
        assertThat(shadowOf(app).nextStartedActivity).isNull()
        assertThat(screen.get().isFinishing).isFalse()

        keyguard.setKeyguardLocked(false)
        idle()
        assertThat(shadowOf(app).nextStartedActivity).isNull()
        assertThat(screen.get().isFinishing).isFalse()
        leave(screen)
    }

    @Test
    fun `a page asked for as the call ends opens all the same`() {
        val screen = open("a")
        registry.endAndLetGo(ended(), id = "a")
        screen.get().openInApp(SpiralTarget.AgentLimit("mine"))
        assertThat(shadowOf(app).nextStartedActivity.dataString).isEqualTo("app:@me:spiral.test/AgentLimit(id=mine)")
        assertThat(registry.hungUp).isEmpty()
        screen.pause().stop().destroy()
        idle()
    }

    @Test
    fun `reopened from the bar before the minimised screen's late stop, the call is seen, and that stop doesn't end it`() {
        val minimised = open("a")
        minimised.get().onBackPressedDispatcher.onBackPressed()
        // The person taps the bar at once: a new screen starts before the old one stops
        val reopened = open("a", followsCall = true)
        assertThat(registry.seen).containsExactly(true, false, true).inOrder()

        minimised.pause().stop().destroy()
        assertThat(registry.seen).containsExactly(true, false, true).inOrder()
        leave(reopened)
    }

    @Test
    fun `minimised into the floating window, the call is still seen until the window closes`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        val screen = open("a")
        ReflectionHelpers.setField(screen.get(), "pipSpec", PipSpec(isAllowed = true, callId = "a", isMuted = false, stage = null))
        screen.get().onBackPressedDispatcher.onBackPressed()
        assertThat(registry.seen).containsExactly(true)
        // The window closed with its ✕
        screen.pause().stop()
        assertThat(registry.seen).containsExactly(true, false).inOrder()
        screen.destroy()
        idle()
    }

    @Test
    fun `Back on a live video call goes into the floating window over the app, the call and its screen kept`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        val screen = open("a")
        // As the screen's composition says while video is live: the peer's picture or our camera
        ReflectionHelpers.setField(screen.get(), "pipSpec", PipSpec(isAllowed = true, callId = "a", isMuted = false, stage = null))

        screen.get().onBackPressedDispatcher.onBackPressed()
        idle()

        assertThat(screen.get().isInPictureInPictureMode).isTrue()
        assertThat(screen.get().isFinishing).isFalse()
        assertThat(registry.hungUp).isEmpty()
        leave(screen)
    }

    @Test
    fun `Back on a live video call where PiP isn't there minimises to the bar, never hanging up`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, false)
        val screen = open("a")
        ReflectionHelpers.setField(screen.get(), "pipSpec", PipSpec(isAllowed = true, callId = "a", isMuted = false, stage = null))

        screen.get().onBackPressedDispatcher.onBackPressed()
        idle()

        assertThat(screen.get().isInPictureInPictureMode).isFalse()
        assertThat(screen.get().isFinishing).isTrue()
        assertThat(registry.hungUp).isEmpty()
        leave(screen)
    }

    // Review of the 1.0.5 parity lane (M1): a video call in its floating window whose ring is refused comes back to full size for the
    // alert. The registry's showEnd opens the screen by the call's id; Android brings a singleTask screen in PiP back to full size for
    // that start (here said by hand, as Robolectric has no window manager), and the screen, now the call's own, shows the alert
    @Test
    fun `a refused ring of a call in its floating window brings the screen back to show its alert`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        // Reopened from the bar, then minimised into the floating window
        val screen = open("a", followsCall = true)
        ReflectionHelpers.setField(screen.get(), "pipSpec", PipSpec(isAllowed = true, callId = "a", isMuted = false, stage = null))
        screen.get().onBackPressedDispatcher.onBackPressed()
        screen.get().onPictureInPictureModeChanged(true, Configuration())
        idle()
        assertThat(screen.get().isInPictureInPictureMode).isTrue()

        registry.put(
            CallSessionState.INITIAL.copy(
                state = CallState.ENDED,
                end = CallEnd.Failed(CallFailure.RING_REFUSED),
                ringRefusal = RingRefusal(UserId("@mira:spiral.test"), insecureDevices = null),
            ),
            id = "a",
        )
        idleFor(10_000)
        // The window draws only the stage: the alert waits, and the screen with it
        assertThat(ShadowDialog.getLatestDialog()?.isShowing ?: false).isFalse()
        assertThat(screen.get().isFinishing).isFalse()

        screen.newIntent(SpiralCallActivity.openIntent(app, "a").setFlags(0))
        ReflectionHelpers.setField(shadowOf(screen.get()), "isInPictureInPictureMode", false)
        screen.get().onPictureInPictureModeChanged(false, Configuration())
        idleFor(10_000)

        assertThat(screen.get().shownCallId).isEqualTo("a")
        assertThat(screen.get().saysTheEndOf("a")).isTrue()
        assertThat(registry.isCallScreenInWindow.value).isFalse()
        assertThat(ShadowDialog.getLatestDialog()?.isShowing).isTrue()
        assertThat(screen.get().isFinishing).isFalse()
        screen.get().send(CallScreenEvent.CallAnyway)
        idle()
        assertThat(registry.started).hasSize(1)
        ShadowDialog.getLatestDialog()?.dismiss()
        leave(screen)
    }

    /** Gone, with nothing queued: the main thread's frames are shared by the tests that come after. */
    private fun leave(screen: ActivityController<SpiralCallActivity>) {
        screen.pause().stop().destroy()
        idle()
    }

    // endregion

    private fun open(id: String, followsCall: Boolean = false): ActivityController<SpiralCallActivity> {
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTED), id = id)
        registry.slots.value = Slots(active = ref(id))
        val controller = buildScreen(SpiralCallActivity.openIntent(app, id, followsCall).setFlags(0))
        controller.get().setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
        controller.setup()
        idle()
        return controller
    }

    private fun ref(id: String) = CallRef(id, "@me:spiral.test", "!$id:spiral.test")

    /** Hung up here: the end is said at once (a peer's end lingers 1.5 s on the wall clock, which a test doesn't wait for). */
    private fun ended() = CallSessionState.INITIAL.copy(state = CallState.CONNECTED, end = CallEnd.UserHungUp)

    private fun idleFor(ms: Long) = ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS)

    // endregion

    private fun launch(saved: Bundle? = null): ActivityController<SpiralCallActivity> {
        val controller = buildScreen(startIntent())
        // The app's theme in the app; here AppCompat's own
        controller.get().setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
        if (saved == null) controller.setup() else controller.setup(saved)
        idle()
        return controller
    }

    /** As Android recreates a screen: its state saved, the old one gone, a new one made from that state. */
    private fun recreate(screen: ActivityController<SpiralCallActivity>): ActivityController<SpiralCallActivity> {
        val saved = Bundle()
        screen.saveInstanceState(saved).pause().stop().destroy()
        return launch(saved)
    }

    private fun idle() = ShadowLooper.idleMainLooper()

    @Suppress("DEPRECATION")
    private fun answerThePrompt(screen: ActivityController<SpiralCallActivity>, granted: Boolean) {
        val prompt = shadowOf(screen.get()).lastRequestedPermission
        val result = if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        // As the framework's dispatch does before the answer: the request is over, so the next one isn't answered at once, empty
        ReflectionHelpers.setField(screen.get(), "mHasCurrentPermissionsRequest", false)
        screen.get().onRequestPermissionsResult(prompt.requestCode, prompt.requestedPermissions, IntArray(prompt.requestedPermissions.size) { result })
        idle()
    }

    private fun startIntent(room: String = "!dm:spiral.test", media: CallMedia = CallMedia.AUDIO): Intent =
        SpiralCallActivity.startIntent(app, SessionId("@me:spiral.test"), RoomId(room), media).setFlags(0)
}
