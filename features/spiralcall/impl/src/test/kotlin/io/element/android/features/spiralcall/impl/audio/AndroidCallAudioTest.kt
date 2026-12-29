/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.impl.telecom.NoTelecom
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.shadows.ShadowLooper

/** K1–K3 § 6.6, W7 § 5.5 and § 10.3 on Robolectric's audio manager: focus, mode, routes, phone calls, a silenced microphone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AndroidCallAudioTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val shadow: ShadowAudioManager = shadowOf(audioManager)
    private val tones = RecordingTonePlayer()
    private val speaker = device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    private val earpiece = device(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
    private val headset = device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

    @Before
    fun phone() {
        shadow.setAvailableCommunicationDevices(listOf(speaker, earpiece))
        // What Android 11 and older are asked instead
        shadow.setOutputDevices(listOf(speaker, earpiece))
        audioManager.mode = AudioManager.MODE_NORMAL
    }

    @Test
    fun `the first claim takes the focus for voice and the communication mode, and the last release gives both back`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("a", CallMedia.AUDIO, CallScope.DIRECT)

        val focus = shadow.lastAudioFocusRequest
        assertThat(focus.audioFocusRequest.audioAttributes.usage).isEqualTo(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        assertThat(focus.durationHint).isEqualTo(AudioManager.AUDIOFOCUS_GAIN)
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)

        audio.claim("b", CallMedia.AUDIO, CallScope.DIRECT)
        audio.release("a")
        // Still b's
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)
        assertThat(shadow.lastAbandonedAudioFocusRequest).isNull()

        audio.release("b")
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_NORMAL)
        assertThat(shadow.lastAbandonedAudioFocusRequest).isSameInstanceAs(focus.audioFocusRequest)
        assertThat(audioManager.communicationDevice).isNull()
        assertThat(tones.played.last()).isEqualTo("stop")
    }

    @Test
    fun `a voice call starts on the earpiece, a video call on the speaker`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("voice", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Earpiece)
        audio.release("voice")

        audio.claim("video", CallMedia.VIDEO, CallScope.DIRECT)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    }

    @Test
    fun `one's assistant is talked to on the speaker, unless a headset carries the sound`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("assistant", CallMedia.AUDIO, CallScope.ASSISTANT)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        audio.release("assistant")

        shadow.setAvailableCommunicationDevices(listOf(speaker, earpiece, headset))
        audio.claim("assistant", CallMedia.AUDIO, CallScope.ASSISTANT)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        assertThat(audio.routes.value.hasExternal).isTrue()
    }

    @Test
    fun `the interpreter's start brings its call off the earpiece, and an earpiece picked after it stays`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("assistant", CallMedia.AUDIO, CallScope.ASSISTANT)
        audio.selectRoute(AudioRoute.Earpiece)
        // Another call's start is no news to the one in use
        audio.interpreterStarted("other")
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)

        audio.interpreterStarted("assistant")
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertThat(audio.routes.value.selected).isEqualTo(AudioRoute.Speaker)
        audio.selectRoute(AudioRoute.Earpiece)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
    }

    @Test
    fun `the interpreter's start leaves the sound where a headset has it`() {
        shadow.setAvailableCommunicationDevices(listOf(speaker, earpiece, headset))
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("assistant", CallMedia.AUDIO, CallScope.ASSISTANT)
        audio.interpreterStarted("assistant")
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        // Nor off the earpiece the person picked over the headset: the headset is still connected
        audio.selectRoute(AudioRoute.Earpiece)
        audio.interpreterStarted("assistant")
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
    }

    @Test
    fun `a headset that goes leaves an assistant voice call on the speaker`() {
        shadow.setAvailableCommunicationDevices(listOf(speaker, earpiece, headset))
        shadow.addOutputDevice(headset, false)
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("assistant", CallMedia.AUDIO, CallScope.ASSISTANT)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

        shadow.setAvailableCommunicationDevices(listOf(speaker, earpiece))
        shadow.removeOutputDevice(headset, true)
        ShadowLooper.idleMainLooper()

        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    }

    @Test
    fun `a headset that goes from a person's voice call leaves it on the earpiece`() {
        shadow.setAvailableCommunicationDevices(listOf(speaker, earpiece, headset))
        shadow.addOutputDevice(headset, false)
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)
        audio.selectRoute(AudioRoute.Speaker)
        audio.selectRoute(AudioRoute.Earpiece)
        audio.selectRoute(audio.routes.value.available.filterIsInstance<AudioRoute.External>().single())
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

        shadow.setAvailableCommunicationDevices(listOf(speaker, earpiece))
        shadow.removeOutputDevice(headset, true)
        ShadowLooper.idleMainLooper()

        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
    }

    @Test
    fun `the person's pick puts the call where they said`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)

        audio.selectRoute(AudioRoute.Speaker)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        audio.selectRoute(AudioRoute.Earpiece)
        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
    }

    @Test
    fun `a camera turned on puts a voice call on the speaker`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)

        audio.cameraTurnedOn("call")

        assertThat(audioManager.communicationDevice?.type).isEqualTo(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    }

    @Test
    fun `a phone call that takes the focus holds, and its end gives the mode back`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)
        val listener = shadow.lastAudioFocusRequest.listener

        audioManager.mode = AudioManager.MODE_IN_CALL
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertThat(audio.isPhoneCallActive.value).isTrue()

        audioManager.mode = AudioManager.MODE_NORMAL
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertThat(audio.isPhoneCallActive.value).isFalse()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)
    }

    @Test
    fun `a phone call already on when the call starts holds it, and its mode is never ours to set or give back`() {
        audioManager.mode = AudioManager.MODE_IN_CALL
        val audio = AndroidCallAudio(context, tones, NoTelecom)

        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(audio.isPhoneCallActive.value).isTrue()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_CALL)
        // The phone call's route stays the phone call's
        assertThat(audioManager.communicationDevice).isNull()

        audio.release("call")
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_CALL)
    }

    @Test
    fun `a release during a phone call takes away only our own communication mode`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)

        audioManager.mode = AudioManager.MODE_IN_CALL
        audio.release("call")

        // Android keeps a mode per app: our MODE_NORMAL ends our MODE_IN_COMMUNICATION, the phone call keeps MODE_IN_CALL. The
        // shadow keeps one mode, so it shows that the call was made
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_NORMAL)
    }

    @Test
    fun `a communication mode we found isn't given back, ours ends with MODE_NORMAL`() {
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)

        audio.release("call")

        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_NORMAL)
    }

    @Test
    fun `the focus is asked for so that it can come later, when a phone call ends`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)

        assertThat(shadow.lastAudioFocusRequest.audioFocusRequest.acceptsDelayedFocusGain()).isTrue()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below Android 12 a call started during a phone call resumes when the phone call ends`() {
        audioManager.mode = AudioManager.MODE_IN_CALL
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)
        assertThat(audio.isPhoneCallActive.value).isTrue()

        audioManager.mode = AudioManager.MODE_NORMAL
        ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)

        assertThat(audio.isPhoneCallActive.value).isFalse()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_IN_COMMUNICATION)
    }

    @Test
    fun `a step of giving the audio back that throws doesn't keep the others from running`() {
        val failing = object : CallTonePlayer {
            override fun play(tone: CallTone) = Unit
            override fun stop() = throw IllegalStateException("released twice")
        }
        val audio = AndroidCallAudio(context, failing, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)
        val focus = shadow.lastAudioFocusRequest.audioFocusRequest

        audio.release("call")

        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_NORMAL)
        assertThat(shadow.lastAbandonedAudioFocusRequest).isSameInstanceAs(focus)
        assertThat(audioManager.communicationDevice).isNull()
    }

    @Test
    fun `another loss of the focus isn't a hold`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)

        shadow.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)

        assertThat(audio.isPhoneCallActive.value).isFalse()
    }

    @Test
    fun `a microphone Android records silence for is marked blocked, and clears with the last call`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.isSilenced = { true }
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)

        val recording = shadow.createActiveRecordingConfiguration(1, android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, context.packageName)
        shadow.setActiveRecordingConfigurations(listOf(recording), true)
        ShadowLooper.idleMainLooper()
        assertThat(audio.isMicrophoneSilenced.value).isTrue()

        audio.release("call")
        assertThat(audio.isMicrophoneSilenced.value).isFalse()
    }

    @Test
    fun `a microphone that records is not marked`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("call", CallMedia.AUDIO, CallScope.DIRECT)

        val recording = shadow.createActiveRecordingConfiguration(1, android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, context.packageName)
        shadow.setActiveRecordingConfigurations(listOf(recording), true)
        ShadowLooper.idleMainLooper()

        assertThat(audio.isMicrophoneSilenced.value).isFalse()
    }

    @Test
    fun `tones go to the player`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.playTone(CallTone.RINGBACK)
        audio.stopTone()
        assertThat(tones.played).containsExactly("RINGBACK", "stop").inOrder()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    @Suppress("DEPRECATION")
    fun `below Android 12 the speakerphone carries the route, and the last release turns it off`() {
        val audio = AndroidCallAudio(context, tones, NoTelecom)
        audio.claim("video", CallMedia.VIDEO, CallScope.DIRECT)
        assertThat(audioManager.isSpeakerphoneOn).isTrue()

        audio.selectRoute(AudioRoute.Earpiece)
        assertThat(audioManager.isSpeakerphoneOn).isFalse()

        audio.selectRoute(AudioRoute.Speaker)
        audio.release("video")
        assertThat(audioManager.isSpeakerphoneOn).isFalse()
        assertThat(audioManager.mode).isEqualTo(AudioManager.MODE_NORMAL)
    }

    private fun device(type: Int): AudioDeviceInfo = AudioDeviceInfoBuilder.newBuilder().setType(type).build()

    private class RecordingTonePlayer : CallTonePlayer {
        val played = mutableListOf<String>()

        override fun play(tone: CallTone) {
            played += tone.name
        }

        override fun stop() {
            played += "stop"
        }
    }
}
