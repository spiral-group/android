/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TelecomStep
import io.element.android.features.spiralcall.impl.telecom.CallTelecom
import io.element.android.features.spiralcall.impl.telecom.TelecomActions
import io.element.android.features.spiralcall.impl.telecom.TelecomAudioListener
import io.element.android.features.spiralcall.impl.telecom.TelecomEndpoint
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * Android 1.0.1 T1 on Robolectric's audio manager: a call Telecom has is Telecom's to focus, put in `MODE_IN_COMMUNICATION` and route
 * (T0 record row 4); its routes are Telecom's endpoints, picked with the same rules; Telecom's holds are phone-call holds.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AndroidCallAudioTelecomTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val shadow: ShadowAudioManager = shadowOf(audioManager)
    private val telecom = AudioTelecom()
    private val audio by lazy { AndroidCallAudio(context, SilentTones, telecom) }

    private val earpiece = TelecomEndpoint("ear", TelecomEndpoint.Kind.EARPIECE, "Earpiece")
    private val speaker = TelecomEndpoint("spk", TelecomEndpoint.Kind.SPEAKER, "Speaker")
    private val buds = TelecomEndpoint("bt", TelecomEndpoint.Kind.BLUETOOTH, "Buds")

    /** As Telecom lists it: like buds, with nothing that says it is a watch. */
    private val watch = TelecomEndpoint("watch", TelecomEndpoint.Kind.BLUETOOTH, "Wrist")
    private val wired = TelecomEndpoint("wire", TelecomEndpoint.Kind.WIRED, "Headphones")

    @Before
    fun phone() {
        val devices = listOf(device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER), device(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE))
        shadow.setAvailableCommunicationDevices(devices)
        shadow.setOutputDevices(devices)
        audioManager.mode = AudioManager.MODE_NORMAL
        telecom.held += "a"
    }

    @Test
    fun `a call Telecom has takes no focus, sets no mode and no device, and its release gives back nothing of Telecom's`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), earpiece)
        assertThat(shadow.lastAudioFocusRequest).isNull()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_NORMAL)
        assertThat(audioManager.communicationDevice).isNull()

        // Telecom's mode while the call is on
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audio.release("a")
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)
        assertThat(shadow.lastAbandonedAudioFocusRequest).isNull()
    }

    @Test
    fun `a voice call's route is Telecom's earpiece, a video call asks Telecom for the speaker`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), earpiece)
        assertThat(audio.routes.value).isEqualTo(AudioRoutes(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Earpiece))
        assertThat(telecom.requested).isEmpty()
        audio.release("a")

        telecom.held += "v"
        audio.claim("v", CallMedia.VIDEO, CallScope.DIRECT)
        telecom.listener.onEndpoints("v", listOf(earpiece, speaker), earpiece)
        assertThat(telecom.requested).containsExactly("v" to "spk")
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Speaker)
    }

    @Test
    fun `the person's pick is asked of Telecom, a headset among the routes by its name`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), earpiece)
        audio.selectRoute(AudioRoute.Speaker)
        assertThat(telecom.requested.last()).isEqualTo("a" to "spk")

        // Buds connect: Telecom moves the sound there itself, and the call follows
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker, buds), buds)
        val headset = audio.routes.value.available.filterIsInstance<AudioRoute.External>().single()
        assertThat(headset.name).isEqualTo("Buds")
        assertThat(headset.kind).isEqualTo(AudioRoute.External.Kind.BLUETOOTH)
        assertThat(audio.routes.value.selected).isEqualTo(headset)

        audio.selectRoute(AudioRoute.Earpiece)
        assertThat(telecom.requested.last()).isEqualTo("a" to "ear")
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker, buds), earpiece)
        audio.selectRoute(headset)
        assertThat(telecom.requested.last()).isEqualTo("a" to "bt")
    }

    @Test
    fun `the interpreter's start asks Telecom for the speaker, once, unless Telecom has the sound on a headset`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.ASSISTANT)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), speaker)
        audio.interpreterStarted("a")
        assertThat(telecom.requested).isEmpty()
        audio.selectRoute(AudioRoute.Earpiece)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), earpiece)
        audio.interpreterStarted("a")
        assertThat(telecom.requested).containsExactly("a" to "ear", "a" to "spk").inOrder()
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), speaker)

        telecom.listener.onEndpoints("a", listOf(earpiece, speaker, buds), buds)
        audio.interpreterStarted("a")
        assertThat(telecom.requested).hasSize(2)
        assertThat(audio.routes.value.selected).isInstanceOf(AudioRoute.External::class.java)
        // It goes: the call with the assistant is on the speaker again, not at the ear
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), earpiece)
        assertThat(telecom.requested.last()).isEqualTo("a" to "spk")
        assertThat(telecom.requested).hasSize(3)
    }

    @Test
    fun `the sound moved from outside the app (the system's switcher, a car) is the call's pick, not asked back`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), earpiece)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), speaker)
        assertThat(telecom.requested).isEmpty()
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Speaker)
    }

    @Test
    fun `Telecom's hold for a phone call holds the calls, and only no call on the line ends it`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onSystemHold(true)
        assertThat(audio.isPhoneCallActive.value).isTrue()

        // Another app's call has the communication mode too: still held
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        ShadowLooper.idleMainLooper()
        assertThat(audio.isPhoneCallActive.value).isTrue()

        audioManager.mode = AudioManager.MODE_NORMAL
        ShadowLooper.idleMainLooper()
        assertThat(audio.isPhoneCallActive.value).isFalse()
        assertThat(telecom.phoneCallsOver).isEqualTo(1)
    }

    @Test
    fun `a SIM call's hold is over when the mode leaves its MODE_IN_CALL, as Telecom gives ours MODE_IN_COMMUNICATION back`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        ShadowLooper.idleMainLooper()
        // As on the emulator: Telecom holds ours, then the SIM call takes MODE_IN_CALL
        telecom.listener.onSystemHold(true)
        audioManager.mode = AudioManager.MODE_IN_CALL
        ShadowLooper.idleMainLooper()
        assertThat(audio.isPhoneCallActive.value).isTrue()

        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        ShadowLooper.idleMainLooper()
        assertThat(audio.isPhoneCallActive.value).isFalse()
        assertThat(telecom.phoneCallsOver).isEqualTo(1)
    }

    @Test
    fun `Telecom resuming ours ends the hold`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onSystemHold(true)
        telecom.listener.onSystemHold(false)
        assertThat(audio.isPhoneCallActive.value).isFalse()
    }

    @Test
    fun `an answer during a phone call isn't held by the mode under Telecom, which holds the phone call`() {
        audioManager.mode = AudioManager.MODE_IN_CALL
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(audio.isPhoneCallActive.value).isFalse()
    }

    @Test
    fun `a call Telecom loses has its audio from the app again`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(shadow.lastAudioFocusRequest).isNull()
        telecom.listener.onTelecomLost("a")
        assertThat(shadow.lastAudioFocusRequest).isNotNull()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
    }

    @Test
    fun `a call Telecom loses during a phone call is held by it, as an answer on main, and the phone call's mode stays`() {
        audioManager.mode = AudioManager.MODE_IN_CALL
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(audio.isPhoneCallActive.value).isFalse()
        telecom.listener.onTelecomLost("a")
        assertThat(audio.isPhoneCallActive.value).isTrue()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_CALL)

        audioManager.mode = AudioManager.MODE_NORMAL
        ShadowLooper.idleMainLooper()
        assertThat(audio.isPhoneCallActive.value).isFalse()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)
    }

    // Hardening before the 1.0.1 tester build: whose audio is Telecom's is per call (`isTelecomAudio` was one flag for all)
    @Test
    fun `a second call handed back takes the app's audio for itself, and the first one's route is still Telecom's`() {
        telecom.held += "b"
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), earpiece)
        audio.claim("b", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onTelecomLost("b")
        assertThat(shadow.lastAudioFocusRequest).isNotNull()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)

        // The second ends: the first is in use again, and the person's pick for it is asked of Telecom
        audio.release("b")
        audio.selectRoute(AudioRoute.Speaker)
        assertThat(telecom.requested).containsExactly("a" to "spk")
    }

    @Test
    fun `after another call was handed back, Telecom's hold for a phone call still holds the call Telecom has`() {
        telecom.held += "b"
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        audio.claim("b", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onTelecomLost("b")
        audio.release("b")
        telecom.listener.onSystemHold(true)
        assertThat(audio.isPhoneCallActive.value).isTrue()
    }

    @Test
    fun `a call claimed beside one Telecom has, that Telecom never had, takes the app's audio`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(shadow.lastAudioFocusRequest).isNull()
        audio.claim("x", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(shadow.lastAudioFocusRequest).isNotNull()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)
    }

    @Test
    fun `the app's own call ending gives the route back to Telecom's call, the app's focus and mode kept until the last call ends`() {
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)
        telecom.listener.onEndpoints("a", listOf(earpiece, speaker), earpiece)
        audio.claim("x", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)

        // Telecom's call in use again: its endpoint plays, not the device the app set for its own call
        audio.release("x")
        assertThat(audioManager.communicationDevice).isNull()
        audio.selectRoute(AudioRoute.Speaker)
        assertThat(telecom.requested).containsExactly("a" to "spk")
        assertThat(audioManager.communicationDevice).isNull()
        // Only Telecom's call is left: the app's focus and mode stay
        assertThat(shadow.lastAbandonedAudioFocusRequest).isNull()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)

        // The last call is over: both are given back
        audio.release("a")
        assertThat(shadow.lastAbandonedAudioFocusRequest).isNotNull()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_NORMAL)
    }

    @Test
    fun `a call Telecom doesn't have is the app's own, as before`() {
        audio.claim("x", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(shadow.lastAudioFocusRequest).isNotNull()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)
    }

    // A device nobody picked takes the sound only when Telecom puts it there (2026-12-27: a call's sound went to a watch by itself)
    @Test
    fun `a voice call beside a watch stays in the earpiece Telecom chose, and nothing is asked`() {
        claim(CallMedia.AUDIO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker, watch)
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Earpiece)
        pass(5_000)
        endpoints(earpiece, earpiece, speaker, watch)
        assertThat(telecom.requested).isEmpty()
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Earpiece)
        // It stays in the picker, for whoever picks it
        audio.selectRoute(external("Wrist"))
        assertThat(telecom.requested).containsExactly("a" to "watch")
    }

    @Test
    fun `a video call and one with one's assistant start on the speaker beside a watch, once Telecom had its time for a headset`() {
        for ((media, scope) in listOf(CallMedia.VIDEO to CallScope.DIRECT, CallMedia.AUDIO to CallScope.ASSISTANT)) {
            telecom.requested.clear()
            claim(media, scope)
            endpoints(earpiece, earpiece, speaker, watch)
            pass(1_900)
            assertThat(telecom.requested).isEmpty()
            assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Earpiece)
            pass(200)
            assertThat(telecom.requested).containsExactly("a" to "spk")
            assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Speaker)
            audio.release("a")
        }
    }

    @Test
    fun `endpoints that come long after the claim have their time from then`() {
        claim(CallMedia.VIDEO, CallScope.DIRECT)
        pass(1_500)
        endpoints(earpiece, earpiece, speaker, buds)
        pass(1_000)
        endpoints(buds, earpiece, speaker, buds)
        pass(5_000)
        assertThat(telecom.requested).isEmpty()
    }

    @Test
    fun `buds that Telecom still connects keep the sound from every kind of call, and nothing is asked`() {
        for ((media, scope) in KINDS) {
            claim(media, scope)
            endpoints(earpiece, earpiece, speaker, watch, buds)
            pass(600)
            endpoints(buds, earpiece, speaker, watch, buds)
            assertThat(audio.routes.value.selected).isEqualTo(external("Buds"))
            pass(5_000)
            audio.cameraTurnedOn("a")
            audio.interpreterStarted("a")
            pass(5_000)
            assertThat(telecom.requested).isEmpty()
            assertThat(audio.routes.value.selected).isEqualTo(external("Buds"))
            audio.release("a")
        }
    }

    @Test
    fun `wired headphones Telecom has the sound on keep it from every kind of call`() {
        for ((media, scope) in KINDS) {
            claim(media, scope)
            endpoints(wired, speaker, wired)
            pass(5_000)
            assertThat(telecom.requested).isEmpty()
            assertThat(audio.routes.value.selected).isEqualTo(external("Headphones"))
            audio.release("a")
        }
    }

    @Test
    fun `the sound Telecom takes off a watch as the call starts is not the person's pick of the earpiece`() {
        // As in the second call of the log: the watch was still active, and 0.2 s later the sound was in the earpiece
        endpoints(watch, earpiece, speaker, watch)
        claim(CallMedia.AUDIO, CallScope.ASSISTANT)
        pass(200)
        endpoints(earpiece, earpiece, speaker, watch)
        assertThat(telecom.requested).isEmpty()
        pass(5_000)
        assertThat(telecom.requested).containsExactly("a" to "spk")
        endpoints(speaker, earpiece, speaker, watch)

        // Buds come and go: with no earpiece picked, the call with the assistant is on the speaker again
        endpoints(buds, earpiece, speaker, watch, buds)
        pass(5_000)
        endpoints(earpiece, earpiece, speaker, watch)
        pass(5_000)
        assertThat(telecom.requested).containsExactly("a" to "spk", "a" to "spk")
    }

    @Test
    fun `a watch that connects during a call takes nothing, whatever the person picked`() {
        for ((route, endpoint) in listOf(AudioRoute.Speaker to speaker, AudioRoute.Earpiece to earpiece)) {
            claim(CallMedia.AUDIO, CallScope.ASSISTANT)
            endpoints(earpiece, earpiece, speaker)
            audio.selectRoute(route)
            endpoints(endpoint, earpiece, speaker)
            pass(5_000)
            telecom.requested.clear()
            endpoints(endpoint, earpiece, speaker, watch)
            pass(5_000)
            assertThat(telecom.requested).isEmpty()
            assertThat(audio.routes.value.selected).isEqualTo(route)
            // Nor does its going change anything
            endpoints(endpoint, earpiece, speaker)
            pass(5_000)
            assertThat(telecom.requested).isEmpty()
            assertThat(audio.routes.value.selected).isEqualTo(route)
            audio.release("a")
        }
    }

    @Test
    fun `buds that connect during a call take the sound from a picked speaker when Telecom moves it`() {
        claim(CallMedia.AUDIO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker)
        audio.selectRoute(AudioRoute.Speaker)
        endpoints(speaker, earpiece, speaker)
        pass(5_000)
        telecom.requested.clear()
        endpoints(speaker, earpiece, speaker, buds)
        pass(600)
        endpoints(buds, earpiece, speaker, buds)
        pass(5_000)
        assertThat(telecom.requested).isEmpty()
        assertThat(audio.routes.value.selected).isEqualTo(external("Buds"))
    }

    @Test
    fun `buds that go leave the sound to the phone, never to the watch`() {
        for ((scope, asked) in listOf(CallScope.DIRECT to emptyList(), CallScope.ASSISTANT to listOf("a" to "spk"))) {
            telecom.requested.clear()
            claim(CallMedia.AUDIO, scope)
            endpoints(buds, earpiece, speaker, watch, buds)
            pass(5_000)
            // The list first, then where the sound is
            endpoints(buds, earpiece, speaker, watch)
            endpoints(earpiece, earpiece, speaker, watch)
            pass(5_000)
            assertThat(telecom.requested).isEqualTo(asked)
            audio.release("a")
        }
    }

    @Test
    fun `buds whose sound goes first and whose place in the list goes after are not the person's pick of the earpiece`() {
        for ((scope, asked) in listOf(CallScope.DIRECT to emptyList(), CallScope.ASSISTANT to listOf("a" to "spk"))) {
            telecom.requested.clear()
            claim(CallMedia.AUDIO, scope)
            endpoints(buds, earpiece, speaker, watch, buds)
            pass(5_000)
            endpoints(earpiece, earpiece, speaker, watch, buds)
            pass(500)
            endpoints(earpiece, earpiece, speaker, watch)
            pass(5_000)
            assertThat(telecom.requested).isEqualTo(asked)
            audio.release("a")
        }
    }

    @Test
    fun `the earpiece picked outside the app stays when the buds go long after`() {
        claim(CallMedia.AUDIO, CallScope.ASSISTANT)
        endpoints(buds, earpiece, speaker, buds)
        pass(5_000)
        endpoints(earpiece, earpiece, speaker, buds)
        pass(60_000)
        endpoints(earpiece, earpiece, speaker)
        pass(5_000)
        assertThat(telecom.requested).isEmpty()
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Earpiece)
    }

    @Test
    fun `buds that connect after Telecom's time have the sound from the speaker, and it isn't asked back`() {
        for ((media, scope) in listOf(CallMedia.VIDEO to CallScope.DIRECT, CallMedia.AUDIO to CallScope.ASSISTANT)) {
            telecom.requested.clear()
            claim(media, scope)
            endpoints(earpiece, earpiece, speaker, buds)
            pass(2_500)
            endpoints(speaker, earpiece, speaker, buds)
            endpoints(buds, earpiece, speaker, buds)
            pass(5_000)
            assertThat(telecom.requested).containsExactly("a" to "spk")
            assertThat(audio.routes.value.selected).isEqualTo(external("Buds"))
            audio.release("a")
        }
    }

    @Test
    fun `a watch the audio system lists as a call starts doesn't keep a video call from the speaker`() {
        shadow.setAvailableCommunicationDevices(audioManager.availableCommunicationDevices + device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        claim(CallMedia.VIDEO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker, watch)
        pass(5_000)
        assertThat(telecom.requested).containsExactly("a" to "spk")
    }

    @Test
    fun `a picked device that goes leaves the sound to the phone, never to the watch`() {
        claim(CallMedia.AUDIO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker, watch, buds)
        audio.selectRoute(external("Buds"))
        endpoints(buds, earpiece, speaker, watch, buds)
        pass(5_000)
        endpoints(earpiece, earpiece, speaker, watch)
        pass(5_000)
        assertThat(telecom.requested).containsExactly("a" to "bt")
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Earpiece)
    }

    @Test
    fun `a pick as the call starts is asked at once, and buds that connect late don't take it`() {
        claim(CallMedia.AUDIO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker, buds)
        audio.selectRoute(AudioRoute.Speaker)
        assertThat(telecom.requested.last()).isEqualTo("a" to "spk")
        pass(300)
        telecom.requested.clear()
        endpoints(buds, earpiece, speaker, buds)
        assertThat(telecom.requested).containsExactly("a" to "spk")
        endpoints(speaker, earpiece, speaker, buds)
        pass(5_000)
        assertThat(telecom.requested).hasSize(1)
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Speaker)
    }

    @Test
    fun `the system's switcher is followed every time, also back to what the app once asked for`() {
        claim(CallMedia.VIDEO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker)
        assertThat(telecom.requested).containsExactly("a" to "spk")
        for (endpoint in listOf(speaker, earpiece, speaker)) {
            endpoints(endpoint, earpiece, speaker)
            pass(5_000)
        }
        assertThat(telecom.requested).hasSize(1)
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Speaker)
    }

    @Test
    fun `a camera or the interpreter turned on beside a watch moves the call from the earpiece to the speaker`() {
        for (start in listOf<(AndroidCallAudio) -> Unit>({ it.cameraTurnedOn("a") }, { it.interpreterStarted("a") })) {
            telecom.requested.clear()
            claim(CallMedia.AUDIO, CallScope.DIRECT)
            endpoints(earpiece, earpiece, speaker, watch)
            pass(5_000)
            start(audio)
            assertThat(telecom.requested).containsExactly("a" to "spk")
            audio.release("a")
        }
    }

    @Test
    fun `where a phone call had the sound is not the held call's pick`() {
        claim(CallMedia.AUDIO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker, watch)
        pass(5_000)
        telecom.listener.onSystemHold(true)
        endpoints(speaker, earpiece, speaker, watch)
        pass(5_000)
        telecom.listener.onSystemHold(false)
        pass(5_000)
        assertThat(telecom.requested).containsExactly("a" to "ear")
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Earpiece)
    }

    @Test
    fun `after a phone call the buds the call was on have the sound again, whether Telecom gives it back or not`() {
        for (isGivenBack in listOf(true, false)) {
            telecom.requested.clear()
            claim(CallMedia.AUDIO, CallScope.DIRECT)
            endpoints(buds, earpiece, speaker, watch, buds)
            pass(5_000)
            telecom.listener.onSystemHold(true)
            endpoints(earpiece, earpiece, speaker, watch, buds)
            pass(5_000)
            telecom.listener.onSystemHold(false)
            pass(600)
            assertThat(telecom.requested).isEmpty()
            if (isGivenBack) endpoints(buds, earpiece, speaker, watch, buds)
            pass(5_000)
            assertThat(telecom.requested).isEqualTo(if (isGivenBack) emptyList() else listOf("a" to "bt"))
            audio.release("a")
        }
    }

    @Test
    fun `a picked earpiece is asked back after a phone call from buds beside it`() {
        claim(CallMedia.AUDIO, CallScope.DIRECT)
        endpoints(buds, earpiece, speaker, buds)
        audio.selectRoute(AudioRoute.Earpiece)
        endpoints(earpiece, earpiece, speaker, buds)
        pass(5_000)
        telecom.listener.onSystemHold(true)
        endpoints(buds, earpiece, speaker, buds)
        telecom.requested.clear()
        telecom.listener.onSystemHold(false)
        assertThat(telecom.requested).containsExactly("a" to "ear")
    }

    @Test
    fun `a second call's end gives the first its own route back, a watch beside it or not`() {
        telecom.held += "b"
        claim(CallMedia.AUDIO, CallScope.DIRECT)
        endpoints(buds, earpiece, speaker, watch, buds)
        pass(5_000)
        audio.claim("b", CallMedia.AUDIO, CallScope.DIRECT)
        for (call in listOf("a", "b")) telecom.listener.onEndpoints(call, listOf(earpiece, speaker, watch, buds), buds)
        audio.selectRoute(AudioRoute.Speaker)
        for (call in listOf("a", "b")) telecom.listener.onEndpoints(call, listOf(earpiece, speaker, watch, buds), speaker)
        pass(5_000)
        telecom.requested.clear()
        audio.release("b")
        pass(5_000)
        assertThat(telecom.requested).containsExactly("a" to "bt")
    }

    @Test
    fun `a device the app's own audio sees arrive takes nothing from a call of Telecom's`() {
        claim(CallMedia.AUDIO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker)
        // Telecom never had this one: the app watches the devices from here on, until the last call ends
        audio.claim("x", CallMedia.AUDIO, CallScope.DIRECT)
        audio.release("x")
        audio.selectRoute(AudioRoute.Speaker)
        endpoints(speaker, earpiece, speaker)
        val headset = device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        shadow.setAvailableCommunicationDevices(audioManager.availableCommunicationDevices + headset)
        shadow.addOutputDevice(headset, true)
        pass(5_000)
        assertThat(telecom.requested).containsExactly("a" to "spk")
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Speaker)
    }

    @Test
    fun `a call Telecom loses gives its default speaker to a headset the app's own audio has`() {
        claim(CallMedia.VIDEO, CallScope.DIRECT)
        shadow.setAvailableCommunicationDevices(
            listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BLUETOOTH_SCO).map(::device)
        )
        telecom.listener.onTelecomLost("a")
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
    }

    @Test
    fun `a call that ends while Telecom has its time asks for nothing after it`() {
        claim(CallMedia.VIDEO, CallScope.DIRECT)
        endpoints(earpiece, earpiece, speaker, watch)
        audio.release("a")
        pass(5_000)
        assertThat(telecom.requested).isEmpty()
        assertThat(audio.routes.value).isEqualTo(AudioRoutes())
    }

    private fun claim(media: CallMedia, scope: CallScope) = audio.claim("a", media, scope)

    /** Telecom's word for call «a»: where the sound is, and every endpoint there is. */
    private fun endpoints(current: TelecomEndpoint, vararg available: TelecomEndpoint) = audio.onEndpoints("a", available.toList(), current)

    private fun external(name: String) = audio.routes.value.available.filterIsInstance<AudioRoute.External>().single { it.name == name }

    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)

    private fun device(type: Int): AudioDeviceInfo = AudioDeviceInfoBuilder.newBuilder().setType(type).build()

    private companion object {
        val KINDS = listOf(CallMedia.AUDIO to CallScope.DIRECT, CallMedia.VIDEO to CallScope.DIRECT, CallMedia.AUDIO to CallScope.ASSISTANT)
    }

    private object SilentTones : CallTonePlayer {
        override fun play(tone: CallTone) = Unit

        override fun stop() = Unit
    }

    /** Telecom as the call audio sees it. */
    private class AudioTelecom : CallTelecom {
        lateinit var listener: TelecomAudioListener
        val held = mutableSetOf<String>()
        val requested = mutableListOf<Pair<String, String>>()
        var phoneCallsOver = 0

        override fun bind(actions: TelecomActions) = Unit

        override fun update(steps: List<TelecomStep>, slots: Slots) = Unit

        override fun connected(id: String) = Unit

        override fun rang(id: String, ring: SpiralCallQuery) = Unit

        override fun holds(id: String) = id in held

        override fun setAudioListener(listener: TelecomAudioListener) {
            this.listener = listener
        }

        override fun requestEndpoint(id: String, key: String) {
            requested += id to key
        }

        override fun phoneCallOver() {
            phoneCallsOver++
        }
    }
}
