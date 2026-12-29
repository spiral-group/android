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
import android.os.SystemClock
import androidx.annotation.RequiresApi
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.DeviceChange
import io.element.android.features.spiralcall.core.RouteChange
import io.element.android.features.spiralcall.core.SoundEndpoint
import io.element.android.features.spiralcall.core.SoundPick
import io.element.android.features.spiralcall.core.SoundPlace
import io.element.android.features.spiralcall.core.SpeakerRegister
import io.element.android.features.spiralcall.core.TELECOM_SETTLE_MS
import io.element.android.features.spiralcall.core.askOfTelecom
import io.element.android.features.spiralcall.core.followsDevice
import io.element.android.features.spiralcall.core.interpreterMovesToSpeaker
import io.element.android.features.spiralcall.core.isPickedOutside
import io.element.android.features.spiralcall.core.routeAfterDeviceChange
import io.element.android.features.spiralcall.core.startsOnSpeaker
import io.element.android.features.spiralcall.impl.telecom.CallTelecom
import io.element.android.features.spiralcall.impl.telecom.TelecomAudioListener
import io.element.android.features.spiralcall.impl.telecom.TelecomEndpoint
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
 *
 * A call Telecom has (Android 1.0.1 T1, [CallTelecom]) is Telecom's to focus, put in `MODE_IN_COMMUNICATION` and route (T0 record,
 * row 4): this class asks for none of them then, and routes through Telecom's endpoints instead. The speaker is the same
 * [SpeakerRegister]'s; the devices are Telecom's: one nobody picked has the sound only when Telecom puts it there, and «there is a
 * headset» means that Telecom has the sound on it, not that one is listed ([askOfTelecom]). A phone call or another
 * app's that Telecom holds ours for is a phone-call hold, as one the mode shows.
 * Whose audio is Telecom's is per call: a call Telecom lost, or never had, takes the app's focus and mode for itself, and a call
 * Telecom still has stays Telecom's.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<CallAudio>())
class AndroidCallAudio(
    @ApplicationContext context: Context,
    private val tones: CallTonePlayer,
    private val telecom: CallTelecom,
) : CallAudio, TelecomAudioListener {
    init {
        telecom.setAudioListener(this)
    }

    /** Whether Android records silence for this configuration (API 29+); a seam, since a test can't make a silenced one. */
    internal var isSilenced: (AudioRecordingConfiguration) -> Boolean = ::isClientSilenced

    private val audioManager = requireNotNull(context.getSystemService(AudioManager::class.java))
    private val handler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { handler.post(it) }
    private val lock = Any()

    private val owners = LinkedHashSet<String>()
    private var register = SpeakerRegister()

    /** A route the call has over its default. [isPersons]: see [SoundPick]; only Telecom's calls ask. */
    private data class Pick(val route: AudioRoute, val isPersons: Boolean = true)

    /** Each call's own: the earpiece over a headset, one device of several, and for a call of Telecom's the device Telecom gave it. */
    private val picks = mutableMapOf<String, Pick>()

    /** The pick of the call in use. */
    private val picked: AudioRoute? get() = register.current?.let { picks[it] }?.route

    /** Telecom is still placing the sound of its call in use ([TELECOM_SETTLE_MS]). */
    private var isSettling = false

    /** We set `MODE_IN_COMMUNICATION`, and so may give the mode back. */
    private var didSetMode = false

    /** An `AudioFocusRequest` on API 26+. */
    private var focusRequest: Any? = null

    /** The calls whose audio is Telecom's (T1): each decided as it is claimed, and given back to us if Telecom loses that call. */
    private val telecomOwners = HashSet<String>()

    /** We hold the focus, the mode and the device watch for a call that isn't Telecom's: until the last call is over. */
    private var isAppAudio = false

    /** We put a call of ours on a device ([route]): cleared when a call of Telecom's is in use again, so Telecom's route plays. */
    private var isAppRouteSet = false

    /** Under Telecom: a phone call's `MODE_IN_CALL` was seen since Telecom held ours for it. */
    private var isInCallSeen = false

    /** Each Telecom call's endpoints and where its sound is, as Telecom last said. */
    private val telecomEndpoints = mutableMapOf<String, Pair<List<TelecomEndpoint>, TelecomEndpoint?>>()

    /** A route's id for each Telecom endpoint, by its key: the picker's routes are ints. */
    private val telecomRouteIds = mutableMapOf<String, Int>()

    /** The endpoint last asked of Telecom for each call, until the sound is moved from outside the app ([isPickedOutside]). */
    private val telecomRequested = mutableMapOf<String, String>()

    /** The sound went off [device] to the phone and was taken as a pick made outside the app: [before] is the call as it was. */
    private data class LeftDevice(val device: String, val atMs: Long, val before: SpeakerRegister, val after: SpeakerRegister)

    /** The last one: a device that goes from the list right after its sound was going away, and nobody picked the phone. */
    private var leftDevice: LeftDevice? = null

    private val mutablePhoneCall = MutableStateFlow(false)
    override val isPhoneCallActive: StateFlow<Boolean> = mutablePhoneCall.asStateFlow()
    private val mutableSilenced = MutableStateFlow(false)
    override val isMicrophoneSilenced: StateFlow<Boolean> = mutableSilenced.asStateFlow()
    private val mutableRoutes = MutableStateFlow(AudioRoutes())
    override val routes: StateFlow<AudioRoutes> = mutableRoutes.asStateFlow()

    override fun claim(owner: String, media: CallMedia, scope: CallScope) = synchronized(lock) {
        if (!owners.add(owner)) return@synchronized
        if (telecom.holds(owner)) telecomOwners += owner else takeAppAudio()
        if (owners.size == 1) activate()
        // Under Telecom a headset takes the speaker once Telecom has the sound on it (onSettled)
        val hasHeadset = owner !in telecomOwners && externalDevices().isNotEmpty()
        register = register.start(owner, startsOnSpeaker(media, scope, hasExternalRoute = hasHeadset), scope == CallScope.ASSISTANT)
        // A held call of Telecom's gets its own route back when this one ends
        picks.keys.retainAll(telecomOwners)
        settle()
        applyRoute()
    }

    override fun release(owner: String) = synchronized(lock) {
        if (!owners.remove(owner)) return@synchronized
        register = register.release(owner)
        telecomOwners -= owner
        telecomEndpoints.remove(owner)
        telecomRequested.remove(owner)
        picks.remove(owner)
        if (owners.isEmpty()) {
            deactivate()
        } else {
            if (register.current == null) {
                register = register.resume(owners.last())
                settle()
            }
            applyRoute()
        }
    }

    override fun cameraTurnedOn(owner: String) = synchronized(lock) {
        if (register.current != owner || hasExternalRoute(owner)) return@synchronized
        register = register.applyVideoDefault()
        picks.remove(owner)
        applyRoute()
    }

    override fun interpreterStarted(owner: String) = synchronized(lock) {
        if (register.current != owner || !interpreterMovesToSpeaker(register.isSpeakerEnabled, hasExternalRoute(owner))) return@synchronized
        register = register.choose(true)
        picks.remove(owner)
        applyRoute()
    }

    /** Whether a headset has the sound. Telecom's word for a call of Telecom's: a device it only lists may be a watch. */
    private fun hasExternalRoute(owner: String): Boolean =
        if (owner in telecomOwners) telecomEndpoints[owner]?.second?.isExternal == true else externalDevices().isNotEmpty()

    override fun selectRoute(route: AudioRoute) = synchronized(lock) {
        if (owners.isEmpty()) return@synchronized
        register = when (route) {
            AudioRoute.Speaker -> register.choose(true)
            AudioRoute.Earpiece -> register.choose(false)
            is AudioRoute.External -> register.chooseExternal()
        }
        register.current?.let { picks[it] = Pick(route) }
        applyRoute()
    }

    override fun playTone(tone: CallTone) = tones.play(tone)

    override fun stopTone() = tones.stop()

    // region Activation

    /** The first call: the listeners. A call that isn't Telecom's took the app's audio first ([takeAppAudio]). */
    private fun activate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) audioManager.registerAudioRecordingCallback(recordingCallback, handler)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listenToTheMode()
    }

    /**
     * A call whose audio isn't Telecom's, once for all of them: focus, then the mode (saved, to give back), then the devices. Under
     * Telecom, Telecom says whether ours is held for a phone call (onSystemHold): an answer during one holds the phone call.
     */
    private fun takeAppAudio() {
        if (isAppAudio) return
        isAppAudio = true
        isInCallSeen = false
        requestFocus()
        if (audioManager.mode == AudioManager.MODE_IN_CALL) {
            // A phone call is already on: the call starts held (W7 § 10.3), and the mode stays the phone call's
            onPhoneCall(true)
        } else if (!mutablePhoneCall.value) {
            takeTheMode()
        }
        // Telecom's endpoints say which devices there are for its calls
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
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
        // Telecom's route is Telecom's to clear
        if (isAppAudio) safely { clearRoute() }
        isAppRouteSet = false
        safely { giveTheModeBack() }
        safely { abandonFocus() }
        isAppAudio = false
        telecomOwners.clear()
        isInCallSeen = false
        telecomEndpoints.clear()
        telecomRequested.clear()
        picks.clear()
        stopSettling()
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
                if (mode == AudioManager.MODE_IN_CALL && mutablePhoneCall.value) isInCallSeen = true
                when {
                    isAppAudio && mode == AudioManager.MODE_IN_CALL -> onPhoneCall(true)
                    mutablePhoneCall.value && isPhoneCallOver(mode) -> onPhoneCall(false)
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
        isInCallSeen = active && audioManager.mode == AudioManager.MODE_IN_CALL
        if (active) watchThePhoneCall()
        if (!active) {
            // The phone call took the mode; ours comes back with our route. Telecom's calls: Telecom makes them active again, with its mode
            if (telecomOwners.isNotEmpty()) telecom.phoneCallOver()
            if (isAppAudio) takeTheMode()
            settle()
            applyRoute()
        }
    }

    /**
     * Whether [mode] says the phone call that holds ours is over. Our own call's `MODE_IN_COMMUNICATION` would end it at once. Under
     * Telecom, Telecom gives our held call `MODE_IN_COMMUNICATION` when a SIM call ends (seen on API 37), so a SIM call is over when
     * the mode leaves its `MODE_IN_CALL`; another app's call has `MODE_IN_COMMUNICATION` too, and holds ours until no call has the
     * audio (`MODE_NORMAL`) or Telecom makes ours active.
     */
    private fun isPhoneCallOver(mode: Int): Boolean = when {
        isAppAudio -> mode != AudioManager.MODE_RINGTONE
        mode == AudioManager.MODE_NORMAL -> true
        else -> isInCallSeen && mode != AudioManager.MODE_IN_CALL && mode != AudioManager.MODE_RINGTONE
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
            if (mode != AudioManager.MODE_IN_CALL && isPhoneCallOver(mode)) {
                onPhoneCall(false)
            } else {
                handler.postDelayed(phoneCallWatch, PHONE_CALL_WATCH_MS)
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
        // A call of Telecom's has its devices from Telecom ([onEndpoints])
        if (register.current in telecomOwners) return@synchronized
        val isPickGone = change == DeviceChange.GONE && (picked as? AudioRoute.External)?.let { route -> external.none { it.id == route.id } } == true
        // A device arriving takes the sound, as the system's own output would; one leaving gives it to what is left
        if (isPickGone || change == DeviceChange.ARRIVED) dropPick()
        val routeChange = routeAfterDeviceChange(
            change = change,
            speakerIsOutput = change == DeviceChange.GONE && external.isEmpty() && register.isSpeakerEnabled,
            hasExternalOutput = external.isNotEmpty(),
            returnsToSpeaker = register.returnsToSpeaker(isVideo = false),
        )
        register = register.follow(routeChange).first
        if (routeChange == RouteChange.ReturnsToSpeaker) dropPick()
        applyRoute()
    }

    private fun dropPick() {
        register.current?.let { picks.remove(it) }
    }

    /** Puts the call in use where the register and the person's pick say. */
    private fun applyRoute() {
        // A phone call's route is the phone call's: ours comes back when it is over (onPhoneCall)
        if (owners.isEmpty() || mutablePhoneCall.value) return
        // The call in use is Telecom's, or no call is the app's yet: Telecom routes. A device we set for a call of ours would
        // override Telecom's endpoint, so the picker would show one route while the sound plays on another: it is cleared first.
        // The focus and the mode stay ours until the last call is over
        if (register.current in telecomOwners || !isAppAudio) {
            if (isAppRouteSet) {
                isAppRouteSet = false
                safely { clearRoute() }
            }
            return applyTelecomRoute()
        }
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
        isAppRouteSet = true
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

    // region Telecom's routes

    override fun onEndpoints(id: String, available: List<TelecomEndpoint>, current: TelecomEndpoint?) = synchronized(lock) {
        val previous = telecomEndpoints[id]
        telecomEndpoints[id] = available to current
        if (id !in telecomOwners || id !in owners || id != register.current) return@synchronized
        val before = previous?.first?.externalKeys()
        val now = available.externalKeys()
        if (before == now) {
            val pick = picks[id]?.toSound()
            if (isPickedOutside(previous.second?.toSound(), current?.toSound(), telecomRequested[id], pick, isSettling, mutablePhoneCall.value)) {
                val registerBefore = register
                current?.let { adopt(it, isPersons = !isSettling) }
                leftDevice = previous.second?.takeIf { it.isExternal }?.let { LeftDevice(it.key, SystemClock.elapsedRealtime(), registerBefore, register) }
            }
        } else {
            // The call's first endpoints, or a device came or went: Telecom moves the sound itself, and the call follows ([onSettled])
            val gone = before.orEmpty() - now
            if (gone.isNotEmpty()) onEndpointsGone(id, gone, previous?.second, current)
            if (before != null && (now - before).isNotEmpty()) picks[id]?.let { picks[id] = it.copy(isPersons = false) }
            settle()
        }
        applyRoute()
    }

    /** The device that had the sound, or was picked, is gone: the call goes back to the phone. Another one going changes nothing. */
    private fun onEndpointsGone(id: String, gone: Set<String>, previous: TelecomEndpoint?, current: TelecomEndpoint?) {
        val left = leftDevice?.takeIf {
            it.device in gone && it.after == register && SystemClock.elapsedRealtime() - it.atMs < TELECOM_SETTLE_MS
        }
        leftDevice = null
        if (left != null) register = left.before
        val isPickGone = left != null || picks[id]?.toSound()?.key in gone
        if (isPickGone) picks.remove(id)
        if (!isPickGone && previous?.key !in gone) return
        val isOnAnother = current != null && current.isExternal && current.key !in gone
        val routeChange = routeAfterDeviceChange(
            change = DeviceChange.GONE,
            speakerIsOutput = current?.kind == TelecomEndpoint.Kind.SPEAKER || register.isSpeakerEnabled && !isOnAnother,
            hasExternalOutput = isOnAnother,
            returnsToSpeaker = register.returnsToSpeaker(isVideo = false),
        )
        register = register.follow(routeChange).first
        if (routeChange == RouteChange.ReturnsToSpeaker || isOnAnother) picks.remove(id)
    }

    /** Telecom's call in use starts, or comes back, or its devices changed: Telecom has [TELECOM_SETTLE_MS] to place the sound. */
    private fun settle() {
        stopSettling()
        if (register.current !in telecomOwners) return
        isSettling = true
        handler.postDelayed(onSettled, TELECOM_SETTLE_MS)
    }

    private fun stopSettling() {
        isSettling = false
        handler.removeCallbacks(onSettled)
    }

    private val onSettled: Runnable = Runnable {
        synchronized(lock) {
            if (!isSettling) return@synchronized
            isSettling = false
            val call = register.current ?: return@synchronized
            val (available, current) = telecomEndpoints[call] ?: return@synchronized
            // A phone call's place isn't ours: Telecom has its time again when it is over (onPhoneCall)
            if (mutablePhoneCall.value) return@synchronized
            if (current != null && followsDevice(available.map { it.toSound() }, current.toSound(), picks[call]?.toSound())) adopt(current, isPersons = false)
            applyRoute()
        }
    }

    override fun onSystemHold(isHeld: Boolean) = synchronized(lock) {
        if (owners.isEmpty() || telecomOwners.isEmpty()) return@synchronized
        onPhoneCall(isHeld)
    }

    override fun onTelecomLost(id: String) = synchronized(lock) {
        if (!telecomOwners.remove(id)) return@synchronized
        // That call's audio is ours again, as before Telecom: focus, mode, devices and the route. Another call Telecom still has
        // stays Telecom's. As an answer on main: a phone call on the line holds ours, and its mode is never ours to take
        Timber.w("Telecom lost a call: its audio is the app's own")
        telecomEndpoints.remove(id)
        telecomRequested.remove(id)
        // Its devices are named by the app's own audio now
        if (picks[id]?.route is AudioRoute.External) picks.remove(id)
        takeAppAudio()
        if (id == register.current) {
            stopSettling()
            register = register.settle(externalDevices().isNotEmpty()).first
        }
        applyRoute()
    }

    /** [applyRoute] for Telecom's call in use: what [askOfTelecom] says is asked, and else the sound is where Telecom has it. */
    private fun applyTelecomRoute() {
        val call = register.current ?: return
        val (available, current) = telecomEndpoints[call] ?: return
        val ask = askOfTelecom(available.map { it.toSound() }, current?.toSound(), register.isSpeakerEnabled, picks[call]?.toSound(), isSettling)
        if (ask != null) {
            telecomRequested[call] = ask.key
            telecom.requestEndpoint(call, ask.key)
        }
        val hasEarpiece = available.any { it.kind == TelecomEndpoint.Kind.EARPIECE }
        val shownKey = ask?.key ?: current?.key
        val shown = available.firstOrNull { it.key == shownKey }?.toRoute()
        mutableRoutes.value = AudioRoutes(
            available = listOfNotNull(AudioRoute.Earpiece.takeIf { hasEarpiece }, AudioRoute.Speaker) + available.filter { it.isExternal }.map { it.toRoute() },
            // On a device that is gone, before Telecom says where next: the phone
            selected = shown ?: if (hasEarpiece && !register.isSpeakerEnabled) AudioRoute.Earpiece else AudioRoute.Speaker,
        )
    }

    /** Telecom's [current] endpoint becomes the call's own route: as if picked in the app ([isPersons]), or as Telecom's choice. */
    private fun adopt(current: TelecomEndpoint, isPersons: Boolean) {
        val call = register.current ?: return
        register = when (current.kind) {
            TelecomEndpoint.Kind.SPEAKER -> if (register.isSpeakerEnabled) register else register.choose(true)
            TelecomEndpoint.Kind.EARPIECE -> register.choose(false)
            else -> register.chooseExternal()
        }
        picks[call] = Pick(current.toRoute(), isPersons)
        telecomRequested.remove(call)
    }

    private val TelecomEndpoint.isExternal get() = kind != TelecomEndpoint.Kind.EARPIECE && kind != TelecomEndpoint.Kind.SPEAKER

    private fun List<TelecomEndpoint>.externalKeys() = filter { it.isExternal }.map { it.key }.toSet()

    private fun TelecomEndpoint.toRoute(): AudioRoute = when (kind) {
        TelecomEndpoint.Kind.SPEAKER -> AudioRoute.Speaker
        TelecomEndpoint.Kind.EARPIECE -> AudioRoute.Earpiece
        else -> AudioRoute.External(
            id = telecomRouteIds.getOrPut(key) { telecomRouteIds.size + 1 },
            name = name,
            kind = when (kind) {
                TelecomEndpoint.Kind.BLUETOOTH -> AudioRoute.External.Kind.BLUETOOTH
                TelecomEndpoint.Kind.WIRED -> AudioRoute.External.Kind.WIRED
                else -> AudioRoute.External.Kind.OTHER
            },
        )
    }

    private fun TelecomEndpoint.toSound() = SoundEndpoint(
        key = key,
        place = when (kind) {
            TelecomEndpoint.Kind.SPEAKER -> SoundPlace.SPEAKER
            TelecomEndpoint.Kind.EARPIECE -> SoundPlace.EARPIECE
            else -> SoundPlace.DEVICE
        },
    )

    private fun Pick.toSound() = when (route) {
        AudioRoute.Speaker -> SoundPick(SoundPlace.SPEAKER, isPersons = isPersons)
        AudioRoute.Earpiece -> SoundPick(SoundPlace.EARPIECE, isPersons = isPersons)
        is AudioRoute.External -> SoundPick(SoundPlace.DEVICE, telecomRouteIds.entries.firstOrNull { it.value == route.id }?.key, isPersons)
    }

    // endregion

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
