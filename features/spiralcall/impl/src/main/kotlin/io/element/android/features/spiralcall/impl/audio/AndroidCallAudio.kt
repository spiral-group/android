/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.DeviceChange
import io.element.android.features.spiralcall.core.RouteChange
import io.element.android.features.spiralcall.core.SpeakerRegister
import io.element.android.features.spiralcall.core.routeAfterDeviceChange
import io.element.android.features.spiralcall.core.startsOnSpeaker
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.util.concurrent.Executor

/**
 * [CallAudio] on Android's [AudioManager] (K1–K3 § 6.6, W7 § 5.5, § 10.3). LiveKit runs with no audio handler of its own, so
 * focus, the mode and the route are this class's alone. API 31+ routes with the communication device; below it, with the
 * speakerphone and Bluetooth SCO. Callbacks come on the main thread; every method may be called from any thread.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidCallAudio(
    @ApplicationContext context: Context,
    private val tones: CallTonePlayer,
) : CallAudio {
    /** Whether Android records silence for this configuration (API 29+); a seam, since a test can't make a silenced one. */
    internal var isSilenced: (AudioRecordingConfiguration) -> Boolean = ::isClientSilenced

    private val audioManager = requireNotNull(context.getSystemService(AudioManager::class.java))
    private val handler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { handler.post(it) }
    private val lock = Any()

    private val owners = LinkedHashSet<String>()
    private var register = SpeakerRegister()

    /** Off the speaker, what the person picked: the earpiece over a headset, or one device of several. */
    private var picked: AudioRoute? = null

    /** We set `MODE_IN_COMMUNICATION`, and so may give the mode back. */
    private var didSetMode = false

    /** An `AudioFocusRequest` on API 26+. */
    private var focusRequest: Any? = null

    private val mutablePhoneCall = MutableStateFlow(false)
    override val isPhoneCallActive: StateFlow<Boolean> = mutablePhoneCall.asStateFlow()
    private val mutableSilenced = MutableStateFlow(false)
    override val isMicrophoneSilenced: StateFlow<Boolean> = mutableSilenced.asStateFlow()
    private val mutableRoutes = MutableStateFlow(AudioRoutes())
    override val routes: StateFlow<AudioRoutes> = mutableRoutes.asStateFlow()

    override fun claim(owner: String, media: CallMedia, scope: CallScope) = synchronized(lock) {
        if (!owners.add(owner)) return@synchronized
        if (owners.size == 1) activate()
        register = register.start(owner, startsOnSpeaker(media, scope, hasExternalRoute = externalDevices().isNotEmpty()), scope == CallScope.ASSISTANT)
        picked = null
        applyRoute()
    }

    override fun release(owner: String) = synchronized(lock) {
        if (!owners.remove(owner)) return@synchronized
        register = register.release(owner)
        if (owners.isEmpty()) {
            deactivate()
        } else {
            if (register.current == null) register = register.resume(owners.last())
            applyRoute()
        }
    }

    override fun cameraTurnedOn(owner: String) = synchronized(lock) {
        if (register.current != owner || externalDevices().isNotEmpty()) return@synchronized
        register = register.applyVideoDefault()
        applyRoute()
    }

    override fun selectRoute(route: AudioRoute) = synchronized(lock) {
        if (owners.isEmpty()) return@synchronized
        register = when (route) {
            AudioRoute.Speaker -> register.choose(true)
            AudioRoute.Earpiece -> register.choose(false)
            is AudioRoute.External -> register.chooseExternal()
        }
        picked = route.takeUnless { it == AudioRoute.Speaker }
        applyRoute()
    }

    override fun playTone(tone: CallTone) = tones.play(tone)

    override fun stopTone() = tones.stop()

    // region Activation

    /** The first call: focus, then the mode (saved, to give back), then the listeners. */
    private fun activate() {
        requestFocus()
        if (audioManager.mode == AudioManager.MODE_IN_CALL) {
            // A phone call is already on: the call starts held (W7 § 10.3), and the mode stays the phone call's
            mutablePhoneCall.value = true
            watchThePhoneCall()
        } else {
            takeTheMode()
        }
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) audioManager.registerAudioRecordingCallback(recordingCallback, handler)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listenToTheMode()
    }

    private fun takeTheMode() {
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        didSetMode = true
    }

    /** The last call is over: everything [activate] took is given back, each step whatever the one before did. */
    private fun deactivate() {
        safely { handler.removeCallbacks(phoneCallWatch) }
        safely { tones.stop() }
        safely { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) safely { audioManager.unregisterAudioRecordingCallback(recordingCallback) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) safely { stopListeningToTheMode() }
        safely { clearRoute() }
        safely { giveTheModeBack() }
        safely { abandonFocus() }
        picked = null
        mutablePhoneCall.value = false
        mutableSilenced.value = false
        mutableRoutes.value = AudioRoutes()
    }

    @Suppress("DEPRECATION")
    private fun requestFocus() {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(VOICE_ATTRIBUTES)
                // During a phone call the request is delayed, and the gain comes when the phone call ends
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(focusListener, handler)
                .build()
            focusRequest = request
            audioManager.requestAudioFocus(request)
        } else {
            audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN)
        }
        // Android 15+ refuses it without a visible activity or our foreground service: the call goes on, a voice message may talk over it
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) Timber.w("The call didn't get the audio focus (%d)", result)
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (focusRequest as? AudioFocusRequest)?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            audioManager.abandonAudioFocus(focusListener)
        }
        focusRequest = null
    }

    // endregion

    // region Phone calls and the microphone

    /** Only a phone call holds the call (W7 § 10.3); any other loss of focus goes on. */
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        synchronized(lock) {
            if (owners.isEmpty()) return@synchronized
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                    if (audioManager.mode == AudioManager.MODE_IN_CALL) onPhoneCall(true)
                AudioManager.AUDIOFOCUS_GAIN -> if (audioManager.mode != AudioManager.MODE_IN_CALL) onPhoneCall(false)
            }
        }
    }

    /** An `AudioManager.OnModeChangedListener` on API 31+: a phone call is seen at once, not only when it takes the focus. */
    private var modeListener: Any? = null

    @RequiresApi(Build.VERSION_CODES.S)
    private fun listenToTheMode() {
        val listener = AudioManager.OnModeChangedListener { mode ->
            synchronized(lock) {
                if (owners.isEmpty()) return@synchronized
                when {
                    mode == AudioManager.MODE_IN_CALL -> onPhoneCall(true)
                    mutablePhoneCall.value && mode != AudioManager.MODE_RINGTONE -> onPhoneCall(false)
                }
            }
        }
        modeListener = listener
        audioManager.addOnModeChangedListener(mainExecutor, listener)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun stopListeningToTheMode() {
        (modeListener as? AudioManager.OnModeChangedListener)?.let { audioManager.removeOnModeChangedListener(it) }
        modeListener = null
    }

    private fun onPhoneCall(active: Boolean) {
        if (mutablePhoneCall.value == active) return
        Timber.i("A phone call %s", if (active) "holds the calls" else "is over")
        mutablePhoneCall.value = active
        if (active) watchThePhoneCall()
        if (!active) {
            // The phone call took the mode; ours comes back with our route
            takeTheMode()
            applyRoute()
        }
    }

    /**
     * Below API 31 there is no mode listener, and a focus that was refused or delayed may never come back to say the phone
     * call is over: its end is read from the mode, once a second, while it holds the calls.
     */
    private fun watchThePhoneCall() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        handler.removeCallbacks(phoneCallWatch)
        handler.postDelayed(phoneCallWatch, PHONE_CALL_WATCH_MS)
    }

    private val phoneCallWatch: Runnable = Runnable {
        synchronized(lock) {
            if (owners.isEmpty() || !mutablePhoneCall.value) return@synchronized
            val mode = audioManager.mode
            if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE) {
                handler.postDelayed(phoneCallWatch, PHONE_CALL_WATCH_MS)
            } else {
                onPhoneCall(false)
            }
        }
    }

    /**
     * Only what we set is undone. Android keeps a mode per app, so `MODE_NORMAL` ends our `MODE_IN_COMMUNICATION` and nobody
     * else's: a phone call keeps `MODE_IN_CALL`. A communication mode we found isn't given back; it was some other call's.
     */
    private fun giveTheModeBack() {
        if (!didSetMode) return
        didSetMode = false
        audioManager.mode = AudioManager.MODE_NORMAL
    }

    private inline fun safely(step: () -> Unit) {
        runCatchingExceptions { step() }.onFailure { Timber.w("A step of giving the call audio back failed: %s", it.javaClass.simpleName) }
    }

    private val recordingCallback by lazy {
        object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                // A non-system app sees only its own recordings
                mutableSilenced.value = configs.any(isSilenced)
            }
        }
    }

    // endregion

    // region Routes

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = onDevices(addedDevices, DeviceChange.ARRIVED)

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = onDevices(removedDevices, DeviceChange.GONE)
    }

    private fun onDevices(devices: Array<out AudioDeviceInfo>, change: DeviceChange) = synchronized(lock) {
        if (owners.isEmpty() || devices.none { it.type in EXTERNAL_TYPES }) return@synchronized
        val external = externalDevices()
        if (change == DeviceChange.GONE && (picked as? AudioRoute.External)?.let { route -> external.none { it.id == route.id } } == true) picked = null
        // A device arriving takes the sound, as the system's own output would; one leaving gives it to what is left
        if (change == DeviceChange.ARRIVED) picked = null
        val routeChange = routeAfterDeviceChange(
            change = change,
            speakerIsOutput = change == DeviceChange.GONE && external.isEmpty() && register.isSpeakerEnabled,
            hasExternalOutput = external.isNotEmpty(),
            returnsToSpeaker = register.returnsToSpeaker(isVideo = false),
        )
        register = register.follow(routeChange).first
        if (routeChange == RouteChange.ReturnsToSpeaker) picked = null
        applyRoute()
    }

    /** Puts the call in use where the register and the person's pick say. */
    private fun applyRoute() {
        // A phone call's route is the phone call's: ours comes back when it is over (onPhoneCall)
        if (owners.isEmpty() || mutablePhoneCall.value) return
        val external = externalDevices()
        val hasEarpiece = deviceOfType(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) != null
        val target = when {
            register.isSpeakerEnabled -> AudioRoute.Speaker
            picked == AudioRoute.Earpiece && hasEarpiece -> AudioRoute.Earpiece
            picked is AudioRoute.External && external.any { it.id == (picked as AudioRoute.External).id } -> picked!!
            external.isNotEmpty() -> external.first().toRoute()
            hasEarpiece -> AudioRoute.Earpiece
            // A tablet has no earpiece
            else -> AudioRoute.Speaker
        }
        route(target, external)
        mutableRoutes.value = AudioRoutes(
            available = listOfNotNull(AudioRoute.Earpiece.takeIf { hasEarpiece }, AudioRoute.Speaker) + external.map { it.toRoute() },
            selected = target,
        )
    }

    private fun route(target: AudioRoute, external: List<AudioDeviceInfo>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val device = when (target) {
                AudioRoute.Speaker -> deviceOfType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                AudioRoute.Earpiece -> deviceOfType(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
                is AudioRoute.External -> external.firstOrNull { it.id == target.id }
            }
            if (device == null || !audioManager.setCommunicationDevice(device)) Timber.w("The call's route %s wasn't set", target.javaClass.simpleName)
        } else {
            routeBelowS(target)
        }
    }

    @Suppress("DEPRECATION")
    private fun routeBelowS(target: AudioRoute) {
        val bluetooth = target is AudioRoute.External && target.kind == AudioRoute.External.Kind.BLUETOOTH
        audioManager.isSpeakerphoneOn = target == AudioRoute.Speaker
        if (bluetooth) {
            audioManager.startBluetoothSco()
            audioManager.isBluetoothScoOn = true
        } else if (audioManager.isBluetoothScoOn) {
            audioManager.isBluetoothScoOn = false
            audioManager.stopBluetoothSco()
        }
    }

    @Suppress("DEPRECATION")
    private fun clearRoute() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.clearCommunicationDevice()
        } else {
            audioManager.isSpeakerphoneOn = false
            if (audioManager.isBluetoothScoOn) {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            }
        }
    }

    /** Where a call can sound besides the phone itself; API 31+ by what the system offers for communication. */
    private fun externalDevices(): List<AudioDeviceInfo> = outputs().filter { it.type in EXTERNAL_TYPES }

    private fun deviceOfType(type: Int) = outputs().firstOrNull { it.type == type }

    private fun outputs(): List<AudioDeviceInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        audioManager.availableCommunicationDevices
    } else {
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
    }

    // endregion

    companion object {
        private const val PHONE_CALL_WATCH_MS = 1_000L

        private val VOICE_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        /** Headsets, cars, hearing aids: what takes the sound from the phone. ECA's list (`DefaultCallAudioDeviceController`). */
        private val EXTERNAL_TYPES = buildSet {
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(AudioDeviceInfo.TYPE_USB_DEVICE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) add(AudioDeviceInfo.TYPE_USB_HEADSET)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) add(AudioDeviceInfo.TYPE_HEARING_AID)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }
}

private fun isClientSilenced(configuration: AudioRecordingConfiguration): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && configuration.isClientSilenced

private fun AudioDeviceInfo.toRoute() = AudioRoute.External(
    id = id,
    name = productName?.toString().orEmpty(),
    kind = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> AudioRoute.External.Kind.BLUETOOTH
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> AudioRoute.External.Kind.WIRED
        AudioDeviceInfo.TYPE_USB_DEVICE -> AudioRoute.External.Kind.USB
        else -> when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && type == AudioDeviceInfo.TYPE_USB_HEADSET -> AudioRoute.External.Kind.USB
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET -> AudioRoute.External.Kind.BLUETOOTH
            else -> AudioRoute.External.Kind.OTHER
        }
    },
)
