/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.ConnectionQuality
import io.element.android.features.spiralcall.core.SubscriptionPlan
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.transport.CallTransport
import io.element.android.features.spiralcall.impl.transport.CallVideo
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.features.spiralcall.impl.transport.TransportSnapshot
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinConfiguration
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val OWN_USER = "@me:spiral.test"
const val OWN_IDENTITY = "$OWN_USER:PHONE"
const val PEER_USER = "@peer:spiral.test"
const val PEER_IDENTITY = "$PEER_USER:PIXEL"

/** Everything the fakes were asked, in order, so a test reads the order of the steps as one list. */
class CallLog {
    val entries = mutableListOf<String>()

    operator fun plusAssign(entry: String) {
        entries += entry
    }

    fun count(entry: String) = entries.count { it == entry }

    fun indexOf(entry: String) = entries.indexOf(entry)
}

fun membership(userId: String, device: String) = SpiralRtcMembership(UserId(userId), DeviceId(device), "$userId:$device", language = null)

val OWN_MEMBERSHIP = membership(OWN_USER, "PHONE")
val PEER_MEMBERSHIP = membership(PEER_USER, "PIXEL")

class FakeSpiralRtcSession(private val log: CallLog) : SpiralRtcSession {
    override val ownIdentity = OWN_IDENTITY
    private val updatesChannel = Channel<SpiralRtcUpdate>(Channel.UNLIMITED)
    override val updates: Flow<SpiralRtcUpdate> = updatesChannel.receiveAsFlow()

    var join: suspend (SpiralRtcJoinConfiguration) -> Result<Unit> = { Result.success(Unit) }
    var credentials: suspend () -> Result<SpiralRtcCredentials> = { Result.success(CREDENTIALS) }
    var memberships: suspend () -> Result<List<SpiralRtcMembership>> = { Result.success(emptyList()) }
    var notificationEventId: suspend () -> Result<EventId?> = { Result.success(RING_EVENT) }
    var updateLanguage: suspend (String?) -> Result<Unit> = { Result.success(Unit) }
    var leave: suspend () -> Result<Unit> = { Result.success(Unit) }
    val joins = mutableListOf<SpiralRtcJoinConfiguration>()
    val languages = mutableListOf<String?>()
    val intents = mutableListOf<CallIntent>()

    fun send(update: SpiralRtcUpdate) {
        updatesChannel.trySend(update)
    }

    override suspend fun isJoined() = Result.success(joins.isNotEmpty())

    override suspend fun join(configuration: SpiralRtcJoinConfiguration): Result<Unit> {
        log += "join"
        joins += configuration
        return join.invoke(configuration)
    }

    override suspend fun leave(): Result<Unit> {
        log += "leave"
        return leave.invoke()
    }

    override suspend fun notificationEventId() = notificationEventId.invoke()

    override suspend fun updateCallIntent(callIntent: CallIntent): Result<Unit> {
        intents += callIntent
        return Result.success(Unit)
    }

    override suspend fun updateLanguage(language: String?): Result<Unit> {
        languages += language
        return updateLanguage.invoke(language)
    }

    override suspend fun transportCredentials(): Result<SpiralRtcCredentials> {
        log += "credentials"
        return credentials.invoke()
    }

    override suspend fun memberships() = memberships.invoke()

    /** What [close] throws, if anything. */
    var closeThrows: Throwable? = null

    override fun close() {
        log += "close"
        updatesChannel.close()
        closeThrows?.let { throw it }
    }

    companion object {
        val CREDENTIALS = SpiralRtcCredentials("https://sfu.spiral.test", "token", OWN_IDENTITY)
        val RING_EVENT = EventId("\$ring")
    }
}

class FakeCallTransport(private val log: CallLog) : CallTransport {
    private val eventsChannel = Channel<TransportEvent>(Channel.UNLIMITED)
    override val events: Flow<TransportEvent> = eventsChannel.receiveAsFlow()

    var connect: suspend (SpiralRtcCredentials) -> Unit = {}
    var setMicrophone: suspend (Boolean) -> Unit = {}
    var setCamera: suspend (Boolean) -> Unit = {}
    var installs: (SpiralRtcKey) -> Boolean = { true }
    var link = SpiralCallLink.Up
    var participants: List<TransportParticipant> = emptyList()
    var tracks: List<TransportTrack> = emptyList()
    var isMicrophoneEnabled = false
    var isCameraEnabled = false

    /** A full reconnect holds our publications back: the camera reads as off, whatever it was asked. */
    var isCameraSetAside = false
    var isFrontCamera = true
    val credentialsUsed = mutableListOf<SpiralRtcCredentials>()
    val plans = mutableListOf<SubscriptionPlan>()

    fun send(event: TransportEvent) {
        eventsChannel.trySend(event)
    }

    override fun snapshot() = TransportSnapshot(
        link = link,
        localIdentity = OWN_IDENTITY,
        participants = participants,
        tracks = tracks,
        identitiesWithEncryptionFailure = emptySet(),
        isLocalEncryptionFailing = false,
        isLocalSpeaking = false,
        localQuality = ConnectionQuality.GOOD,
        isMicrophoneEnabled = isMicrophoneEnabled,
        isCameraEnabled = isCameraEnabled && !isCameraSetAside,
        isFrontCamera = isFrontCamera,
    )

    override suspend fun connect(credentials: SpiralRtcCredentials) {
        log += "connect"
        credentialsUsed += credentials
        connect.invoke(credentials)
        log += "connected"
    }

    override suspend fun disconnect() {
        log += "disconnect"
    }

    override suspend fun setMicrophone(enabled: Boolean) {
        log += "microphone:$enabled"
        setMicrophone.invoke(enabled)
        isMicrophoneEnabled = enabled
    }

    /** What silencing the capture here does, besides the log. */
    var silenceMicrophone: () -> Unit = {}

    override fun silenceMicrophone() {
        log += "silence"
        silenceMicrophone.invoke()
    }

    private val cameraAsks = Mutex()

    /** One ask after another, as the real one takes them. */
    override suspend fun setCamera(enabled: Boolean) {
        log += "camera:$enabled"
        cameraAsks.withLock {
            setCamera.invoke(enabled)
            isCameraEnabled = enabled
        }
    }

    override suspend fun switchCamera() {
        isFrontCamera = !isFrontCamera
    }

    override fun installKey(key: SpiralRtcKey): Boolean {
        log += "key:${key.participantIdentity}:${key.index}"
        return installs(key)
    }

    override fun moveSenders(index: Int) {
        log += "senders:$index"
    }

    override suspend fun applySubscriptions(plan: SubscriptionPlan): Boolean {
        plans += plan
        return true
    }

    /** Each track's gain, as the session said them, each new order once. */
    val gains = mutableListOf<Map<String, Float>>()

    override fun setTrackGains(gains: Map<String, Float>) {
        if (gains != this.gains.lastOrNull()) this.gains += gains
    }

    override suspend fun announceHold(held: Boolean) {
        log += "announce:$held"
    }

    override fun video(identity: String, trackId: String, isLocal: Boolean): CallVideo? = null

    /** What the SFU says of each identity's voice. */
    var levels: Map<String, Double> = emptyMap()

    override fun voiceLevel(identity: String): Double = levels[identity] ?: 0.0

    override suspend fun release() {
        log += "release"
        eventsChannel.close()
    }
}

class FakeCallAudio(private val log: CallLog) : CallAudio {
    override val isPhoneCallActive = MutableStateFlow(false)
    override val isMicrophoneSilenced = MutableStateFlow(false)
    override val routes = MutableStateFlow(AudioRoutes())

    override fun claim(owner: String, media: CallMedia, scope: CallScope) {
        log += "claim"
    }

    override fun release(owner: String) {
        log += "audio-release"
    }

    override fun cameraTurnedOn(owner: String) {
        log += "speaker-for-camera"
    }

    override fun interpreterStarted(owner: String) {
        log += "speaker-for-interpreter"
    }

    /** The person's picks, in order. */
    val picked = mutableListOf<AudioRoute>()

    override fun selectRoute(route: AudioRoute) {
        picked += route
    }

    /** A tone that throws when played. */
    var failingTone: CallTone? = null

    override fun playTone(tone: CallTone) {
        log += "tone:$tone"
        if (tone == failingTone) throw IllegalStateException("no audio track")
    }

    override fun stopTone() {
        log += "stop-tone"
    }
}
