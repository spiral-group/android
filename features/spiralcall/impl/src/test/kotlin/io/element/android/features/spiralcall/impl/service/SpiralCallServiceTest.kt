/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.Manifest
import android.app.Application
import android.app.Notification
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.impl.registry.FakeCallTelecom
import io.element.android.features.spiralcall.impl.session.CallConfig
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.session.FakeCallTransport
import io.element.android.features.spiralcall.impl.session.FakeSpiralRtcSession
import io.element.android.features.spiralcall.impl.session.OWN_MEMBERSHIP
import io.element.android.features.spiralcall.impl.session.PEER_IDENTITY
import io.element.android.features.spiralcall.impl.session.PEER_MEMBERSHIP
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.features.spiralcall.impl.transport.TransportException
import io.element.android.features.spiralcall.impl.ui.EndCurrentCallActivity
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.libraries.di.DependencyInjectionGraphOwner
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallTranslation
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** K1–K3 § 6.4–6.5, K3-4: the types, the refusals, the chronometer, and a stop that waits for the end tone. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = SpiralCallServiceTest.App::class)
class SpiralCallServiceTest {
    private val app: App = ApplicationProvider.getApplicationContext()
    private val appState = app.appState
    private val foreground = app.foreground

    @Test
    fun `a call starts the service as a microphone service with the ongoing call's notification`() {
        assertThat(foreground.start(CALL)).isTrue()
        assertThat(shadowOf(app).nextStartedService.component?.className).isEqualTo(SpiralCallService::class.java.name)
        assertThat(appState.isInCall.value).isTrue()

        val service = runService()

        val shadow = shadowOf(service.get())
        assertThat(service.get().foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        val notification = shadow.lastForegroundNotification
        assertThat(notification.channelId).isEqualTo(SpiralChannels.ONGOING_CALL)
        assertThat(notification.category).isEqualTo(Notification.CATEGORY_CALL)
        assertThat(notification.extras.getCharSequence(Notification.EXTRA_TEXT)).isEqualTo("Calling…")
        assertThat(notification.flags and Notification.FLAG_ONGOING_EVENT).isNotEqualTo(0)
        // Mute, besides the call style's own Hang up
        assertThat(notification.actions.map { it.title.toString() }).contains("Mute microphone")
    }

    @Test
    fun `a call Telecom has runs the service as a phone call too (T1), one it doesn't as before`() {
        app.telecom.held += CALL.callId
        foreground.start(CALL)
        val service = runService()
        assertThat(service.get().foregroundServiceType)
            .isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)

        // Telecom has lost it: the next drawing is a microphone service again
        app.telecom.held.clear()
        foreground.update(CALL.copy(status = "Connected"))
        assertThat(service.get().foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    @Test
    fun `the camera's type follows the camera, added when it turns on and dropped when it turns off, in front or not`() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        appState.isInForeground.value = false
        foreground.start(CALL)
        val service = runService()
        assertThat(service.get().foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        foreground.update(CALL.copy(isCameraOn = true))
        assertThat(service.get().foregroundServiceType)
            .isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)

        foreground.update(CALL.copy(isCameraOn = false))
        assertThat(service.get().foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    @Test
    fun `a camera type Android refuses keeps the call and its service, as a microphone service`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val refused = mutableListOf<String>()
        backgroundScope.launch { foreground.refused.collect { refused += it } }
        runCurrent()
        foreground.start(CALL)
        val service = runService()

        // What Android 14+ does with a while-in-use type added from the background
        shadowOf(service.get()).setThrowInStartForeground(SecurityException("camera from the background"))
        foreground.update(CALL.copy(isCameraOn = true))
        runCurrent()

        assertThat(refused).isEmpty()
        assertThat(shadowOf(service.get()).isStoppedBySelf).isFalse()
        assertThat(foreground.shown.value?.callId).isEqualTo(CALL.callId)
        assertThat(service.get().foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    @Test
    fun `a refused camera type isn't asked for again in the background, until the camera has been off`() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        appState.isInForeground.value = false
        foreground.start(CALL)
        val service = runService()
        shadowOf(service.get()).setThrowInStartForeground(SecurityException("camera from the background"))
        foreground.update(CALL.copy(isCameraOn = true))
        shadowOf(service.get()).setThrowInStartForeground(null)

        foreground.update(CALL.copy(isCameraOn = true, status = "1 person"))
        assertThat(service.get().foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        foreground.update(CALL.copy(isCameraOn = false, status = "1 person"))
        foreground.update(CALL.copy(isCameraOn = true, status = "1 person"))
        assertThat(service.get().foregroundServiceType)
            .isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
    }

    @Test
    fun `a refused camera type is asked for again once the app is in front`() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        appState.isInForeground.value = false
        foreground.start(CALL)
        val service = runService()
        shadowOf(service.get()).setThrowInStartForeground(SecurityException("camera from the background"))
        foreground.update(CALL.copy(isCameraOn = true))
        shadowOf(service.get()).setThrowInStartForeground(null)

        appState.isInForeground.value = true
        foreground.update(CALL.copy(isCameraOn = true, status = "1 person"))

        assertThat(service.get().foregroundServiceType)
            .isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
    }

    @Test
    fun `a refused camera type stops the session's camera, and its state says so`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        appState.isInForeground.value = false
        val call = followedCall()
        val service = runService()
        call.peerJoins()
        shadowOf(service.get()).setThrowInStartForeground(SecurityException("camera from the background"))

        assertThat(call.session.setCamera(true)).isTrue()
        advanceTimeBy(1_000)

        assertThat(call.transport.isCameraEnabled).isFalse()
        assertThat(call.session.state.value.didStopCameraInBackground).isTrue()
        assertThat(call.session.state.value.isOver).isFalse()
    }

    @Test
    fun `start, end and start again before the service ran, it shows the new call and keeps running`() {
        foreground.start(CALL)
        foreground.end(CALL.callId)
        val second = OngoingCall(callId = "second", title = "Bob", status = "Calling…")
        assertThat(foreground.start(second)).isTrue()
        shadowOf(app).clearStartedServices()

        val service = runService()

        assertThat(shadowOf(service.get()).isStoppedBySelf).isFalse()
        assertThat(shadowOf(app).nextStoppedService).isNull()
        assertThat(shadowOf(service.get()).lastForegroundNotification.extras.getCharSequence(Notification.EXTRA_TEXT)).isEqualTo("Calling…")
        assertThat(appState.isInCall.value).isTrue()
    }

    @Test
    fun `two calls both ended before the service ran, it starts in the foreground and stops itself`() {
        foreground.start(CALL)
        foreground.start(OngoingCall(callId = "second", title = "Bob", status = "Calling…"))
        foreground.end("second")
        foreground.end(CALL.callId)
        assertThat(shadowOf(app).nextStoppedService).isNull()

        val service = runService()

        assertThat(shadowOf(service.get()).lastForegroundNotification).isNotNull()
        assertThat(shadowOf(service.get()).isStoppedBySelf).isTrue()
        assertThat(appState.isInCall.value).isFalse()
    }

    @Test
    fun `a call that ends before the service ran leaves the stop to the service, after its startForeground`() {
        foreground.start(CALL)
        shadowOf(app).clearStartedServices()

        foreground.end(CALL.callId)
        assertThat(shadowOf(app).nextStoppedService).isNull()
        assertThat(appState.isInCall.value).isFalse()

        val service = runService()
        assertThat(shadowOf(service.get()).lastForegroundNotification).isNotNull()
        assertThat(shadowOf(service.get()).isStoppedBySelf).isTrue()
    }

    @Test
    fun `the notification shows the active call, whatever updated last, and its Hang up is that call's`() {
        foreground.start(CALL)
        val service = runService()
        val second = OngoingCall(callId = "second", title = "Bob", status = "Calling…")
        foreground.start(second)

        foreground.update(CALL.copy(status = "1 person"))
        assertThat(foreground.shown.value?.callId).isEqualTo("second")
        val drawn = shadowOf(service.get()).lastForegroundNotification
        assertThat(drawn.extras.getCharSequence(Notification.EXTRA_TEXT)).isEqualTo("Calling…")
        val hangUp = shadowOf(drawn.actions.first { it.title.toString() != "Mute microphone" }.actionIntent).savedIntent
        assertThat(hangUp.getStringExtra(SpiralCallActionReceiver.EXTRA_CALL_ID)).isEqualTo("second")
        // Its tap opens that call's screen as one following a call that may be over by now, not as one just answered
        val open = shadowOf(drawn.contentIntent).savedIntent
        assertThat(open.getStringExtra("md.spiral.EXTRA_CALL_ID")).isEqualTo("second")
        assertThat(open.getBooleanExtra(SpiralCallActivity.EXTRA_FOLLOWS_CALL, false)).isTrue()

        foreground.end("second")
        assertThat(foreground.shown.value?.callId).isEqualTo(CALL.callId)
        assertThat(shadowOf(service.get()).lastForegroundNotification.extras.getCharSequence(Notification.EXTRA_TEXT)).isEqualTo("1 person")
    }

    // K3-8: a swap makes the held call the active one; its notification and its Hang up follow
    @Test
    fun `a swap shows the other call, and the call already shown isn't drawn again`() {
        foreground.start(CALL)
        val service = runService()
        foreground.start(OngoingCall(callId = "second", title = "Bob", status = "Calling…"))
        val drawn = shadowOf(service.get()).lastForegroundNotification
        foreground.activate("second")
        assertThat(shadowOf(service.get()).lastForegroundNotification).isSameInstanceAs(drawn)

        foreground.activate(CALL.callId)
        assertThat(foreground.shown.value?.callId).isEqualTo(CALL.callId)
        val swapped = shadowOf(service.get()).lastForegroundNotification
        val hangUp = shadowOf(swapped.actions.first { it.title.toString() != "Mute microphone" }.actionIntent).savedIntent
        assertThat(hangUp.getStringExtra(SpiralCallActionReceiver.EXTRA_CALL_ID)).isEqualTo(CALL.callId)
    }

    @Test
    fun `without the camera permission the camera adds no type`() {
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        foreground.start(CALL.copy(isCameraOn = true))
        val service = runService()
        assertThat(service.get().foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    @Test
    fun `the chronometer counts from the first connected, and not before`() {
        val notification = OngoingCallNotification(app).apply {
            now = { 1_000_000L }
            elapsedRealtime = { 50_000L }
        }
        val connected = notification.build(CALL.copy(connectedAtMs = 20_000L))
        assertThat(connected.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)).isTrue()
        assertThat(connected.`when`).isEqualTo(1_000_000L - 30_000L)

        val ringing = notification.build(CALL)
        assertThat(ringing.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)).isFalse()
        assertThat(ringing.extras.getBoolean(NotificationCompat.EXTRA_SHOW_WHEN)).isFalse()
    }

    @Test
    fun `Android refusing to start the service starts nothing`() {
        foreground.startService = { throw SecurityException("not from the foreground") }

        assertThat(foreground.start(CALL)).isFalse()

        assertThat(foreground.shown.value).isNull()
        assertThat(appState.isInCall.value).isFalse()
    }

    @Test
    fun `startForeground refused inside the service reports the call and stops`() = runTest {
        val refused = mutableListOf<String>()
        backgroundScope.launch { foreground.refused.collect { refused += it } }
        runCurrent()
        foreground.start(CALL)
        val service = Robolectric.buildService(SpiralCallService::class.java).create()
        shadowOf(service.get()).setThrowInStartForeground(SecurityException("not visible"))

        service.startCommand(0, 1)
        runCurrent()

        assertThat(refused).containsExactly(CALL.callId)
        assertThat(shadowOf(service.get()).isStoppedBySelf).isTrue()
        assertThat(appState.isInCall.value).isFalse()
    }

    @Test
    fun `the service stops after the call's end tone, and Hang up on the notification hangs up`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val log = CallLog()
        val rtc = FakeSpiralRtcSession(log)
        val transport = FakeCallTransport(log)
        val session = CallSession(
            id = CALL.callId,
            config = CallConfig(CallScope.DIRECT, CallMedia.AUDIO, isRoomEncrypted = false, hasRoomCall = false, freshCall = FreshCall.RING),
            rtc = rtc,
            transportFactory = { _, _, _ -> transport },
            declines = { MutableSharedFlow() },
            audio = FakeCallAudio(log),
            dispatcher = dispatcher,
            scope = scope,
            elapsedRealtime = { testScheduler.currentTime },
            isMediaUnencrypted = { _, _ -> false },
            startRings = { isAnswer, _ -> !isAnswer },
            translation = FakeSpiralCallTranslation(),
            appLanguage = { "en" },
        )
        assertThat(foreground.start(CALL)).isTrue()
        runService()
        shadowOf(app).clearStartedServices()
        foreground.follow(session, CALL.title, app.resources, scope)
        session.start()
        advanceTimeBy(1_000)
        rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
        transport.participants = listOf(TransportParticipant(PEER_IDENTITY))
        transport.send(TransportEvent.Changed)
        advanceTimeBy(1_000)
        assertThat(foreground.shown.value?.connectedAtMs).isNotNull()

        foreground.onAction(OngoingCallAction.HangUp(CALL.callId))
        advanceTimeBy(300)
        assertThat(log.entries).contains("tone:${CallTone.ENDED}")
        assertThat(shadowOf(app).nextStoppedService).isNull()
        assertThat(appState.isInCall.value).isTrue()

        advanceUntilIdle()
        assertThat(shadowOf(app).nextStoppedService?.component?.className).isEqualTo(SpiralCallService::class.java.name)
        assertThat(appState.isInCall.value).isFalse()
        assertThat(log.entries.indexOf("audio-release")).isGreaterThan(log.entries.indexOf("tone:${CallTone.ENDED}"))
    }

    @Test
    fun `the notification is drawn again only when what it shows changes`() = runTest {
        val call = followedCall()
        val service = runService()
        call.peerJoins()
        val drawn = shadowOf(service.get()).lastForegroundNotification

        // Somebody speaking changes the session's state, not the notification
        call.transport.participants = listOf(TransportParticipant(PEER_IDENTITY, isSpeaking = true))
        call.transport.send(TransportEvent.Changed)
        advanceTimeBy(1_000)

        assertThat(shadowOf(service.get()).lastForegroundNotification).isSameInstanceAs(drawn)
    }

    @Test
    fun `Mute on the notification follows the wish, not the engine`() = runTest {
        val call = followedCall()
        val service = runService()
        call.peerJoins()
        // The engine refuses the mute: still on, but the person asked for silence
        call.transport.setMicrophone = { if (!it) throw TransportException.MicrophoneUnavailable("busy") }

        foreground.onAction(OngoingCallAction.ToggleMute(CALL.callId))
        advanceTimeBy(1_000)

        assertThat(call.session.state.value.isMicrophoneEnabled).isTrue()
        val actions = shadowOf(service.get()).lastForegroundNotification.actions.map { it.title.toString() }
        assertThat(actions).contains("Unmute microphone")
    }

    @Test
    fun `only the app's own card swiped away is the person's leave, never a hidden window Android took away`() = runTest {
        val app = this@SpiralCallServiceTest.app
        val main = ComponentName(app, "io.element.android.x.MainActivity")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(main)
            addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
        var removed = 0
        backgroundScope.launch { foreground.taskRemoved.collect { removed++ } }
        runCurrent()
        foreground.start(CALL)
        val service = runService().get()

        // The person opened another app: Android drops the call's window, which has no card among the recent apps
        service.onTaskRemoved(Intent(app, SpiralCallActivity::class.java))
        // The question before a second call, answered; and a task Android doesn't name
        service.onTaskRemoved(Intent(app, EndCurrentCallActivity::class.java))
        service.onTaskRemoved(null)
        runCurrent()
        assertThat(removed).isEqualTo(0)

        // The card, whatever the app was opened from last
        service.onTaskRemoved(Intent(Intent.ACTION_VIEW).setComponent(main))
        runCurrent()
        assertThat(removed).isEqualTo(1)
    }

    private fun kotlinx.coroutines.test.TestScope.followedCall(): FollowedCall {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val log = CallLog()
        val rtc = FakeSpiralRtcSession(log)
        val transport = FakeCallTransport(log)
        val session = CallSession(
            id = CALL.callId,
            config = CallConfig(CallScope.DIRECT, CallMedia.AUDIO, isRoomEncrypted = false, hasRoomCall = true, freshCall = FreshCall.RING),
            rtc = rtc,
            transportFactory = { _, _, _ -> transport },
            declines = { MutableSharedFlow() },
            audio = FakeCallAudio(log),
            dispatcher = dispatcher,
            scope = scope,
            elapsedRealtime = { testScheduler.currentTime },
            isMediaUnencrypted = { _, _ -> false },
            startRings = { isAnswer, _ -> !isAnswer },
            translation = FakeSpiralCallTranslation(),
            appLanguage = { "en" },
        )
        assertThat(foreground.start(CALL)).isTrue()
        foreground.follow(session, CALL.title, app.resources, scope)
        session.start()
        advanceTimeBy(1_000)
        return FollowedCall(this, session, rtc, transport)
    }

    private class FollowedCall(
        private val test: kotlinx.coroutines.test.TestScope,
        val session: CallSession,
        val rtc: FakeSpiralRtcSession,
        val transport: FakeCallTransport,
    ) {
        fun peerJoins() {
            rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
            transport.participants = listOf(TransportParticipant(PEER_IDENTITY))
            transport.send(TransportEvent.Changed)
            test.advanceTimeBy(1_000)
        }
    }

    private fun runService(): ServiceController<SpiralCallService> =
        Robolectric.buildService(SpiralCallService::class.java).create().startCommand(0, 1)

    class App : Application(), DependencyInjectionGraphOwner {
        val appState = FakeAppForegroundStateService()
        val foreground by lazy { CallForeground(this, appState) }
        val telecom = FakeCallTelecom()
        override val graph: Any by lazy {
            object : SpiralCallBindings {
                override fun callForeground() = foreground
                override fun ongoingCallNotification() = OngoingCallNotification(this@App)
                override fun callTelecom() = telecom
            }
        }
    }

    private companion object {
        val CALL = OngoingCall(callId = "call", title = "Alice", status = "Calling…")
    }
}
