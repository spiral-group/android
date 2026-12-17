/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

/** The call's screen (K1–K3 § 6.7): the microphone before the start, a start from another chat, a recreation mid-start. */
class SpiralCallActivityTest : RobolectricTest() {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val registry = FakeCallRegistry()

    @Before
    fun setUp() {
        SpiralCallActivity.bindingsOf = {
            object : SpiralCallActivityBindings {
                override fun inject(activity: SpiralCallActivity) {
                    activity.registry = registry
                    activity.audio = FakeCallAudio(CallLog())
                    activity.clock = { 0L }
                    activity.appPreferencesStore = InMemoryAppPreferencesStore()
                    activity.featureFlagService = FakeFeatureFlagService()
                    activity.enterpriseService = FakeEnterpriseService()
                    activity.buildMeta = aBuildMeta()
                    activity.members = CallMembers { _, _ -> flowOf(emptyMap()) }
                }
            }
        }
    }

    @After
    fun tearDown() {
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

    /** Gone, with nothing queued: the main thread's frames are shared by the tests that come after. */
    private fun leave(screen: ActivityController<SpiralCallActivity>) {
        screen.pause().stop().destroy()
        idle()
    }

    // endregion

    private fun open(id: String, followsCall: Boolean = false): ActivityController<SpiralCallActivity> {
        registry.put(CallSessionState.INITIAL.copy(state = CallState.CONNECTED), id = id)
        registry.slots.value = Slots(active = ref(id))
        val controller = Robolectric.buildActivity(SpiralCallActivity::class.java, SpiralCallActivity.openIntent(app, id, followsCall).setFlags(0))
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
        val controller = Robolectric.buildActivity(SpiralCallActivity::class.java, startIntent())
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
