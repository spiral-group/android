/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import android.content.Context
import android.os.PowerManager
import io.element.android.features.spiralcall.core.SubscriptionPlan
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.features.spiralcall.core.videoQuality
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.livekit.android.LiveKit
import io.livekit.android.e2ee.E2EEState
import io.livekit.android.events.DisconnectReason
import io.livekit.android.events.RoomEvent
import io.livekit.android.room.Room
import io.livekit.android.room.RoomException
import io.livekit.android.room.participant.LocalParticipant
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.participant.RemoteParticipant
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.DataPublishReliability
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.RemoteAudioTrack
import io.livekit.android.room.track.RemoteTrackPublication
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoQuality
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import livekit.LivekitModels
import livekit.org.webrtc.HardwareVideoEncoderFactory
import timber.log.Timber
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicReference
import io.element.android.features.spiralcall.core.ConnectionQuality as CoreQuality
import io.element.android.features.spiralcall.core.TrackKind as CoreKind
import io.element.android.features.spiralcall.core.TrackSource as CoreSource
import io.element.android.features.spiralcall.core.VideoQuality as CoreVideoQuality
import io.livekit.android.room.participant.ConnectionQuality as LiveKitQuality

/**
 * [CallTransport] over Spiral's LiveKit fork (K1–K3 § 4.4, iOS `LiveKitCallTransport`).
 *
 * Threading (§ 4.3): LiveKit's state flows and events are collected on [callbackDispatcher] (unconfined: in LiveKit's own
 * thread, at once) into one unbounded channel, and nothing is computed there but two stamps a connect needs. Everything else
 * runs where [events] is collected and the methods are called: the session's one-thread dispatcher, which also runs [scope].
 * LiveKit doesn't keep the order of its own events (W7 § 4.8), so connection changes are read from the room's state, and an
 * event only says "look again".
 */
class LiveKitCallTransport internal constructor(
    private val room: LiveKitRoom,
    private val ownIdentity: String,
    /** Null for an unencrypted room. Closed by [release], after the room. */
    private val keys: SpiralKeyProvider?,
    /** The call's work scope, on the session's dispatcher: re-sent holds and the media's converge run here. */
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val isPowerSaveMode: () -> Boolean,
    /**
     * Rust's rule (`spiral_call_media_is_unencrypted`) for a track its publisher declared encrypted or not, in this call: asked by the
     * walk of the track it meets, so one published after the plan was derived is refused by the same walk (iOS `isUnencrypted`).
     */
    private val isMediaUnencrypted: (isTrackEncrypted: Boolean) -> Boolean,
    callbackDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
) : CallTransport {
    private sealed interface Signal {
        /** The room's state or its resume flag moved. */
        data object Look : Signal

        /** [isDuringConnect]: posted while a [connect] was under way, whose throw owns the outcome. */
        class Event(val event: RoomEvent, val isDuringConnect: Boolean) : Signal
    }

    private val inbox = Channel<Signal>(Channel.UNLIMITED)

    // Written by the connect, read where LiveKit posts: a Disconnected is delivered before connect throws (Room.handleDisconnect)
    @Volatile
    private var isConnecting = false
    private val lastDisconnectReason = AtomicReference<DisconnectReason?>(null)

    // The rest is confined to the session's dispatcher.
    private var link: LinkState? = null

    /** What the last [snapshot] said of the link. */
    private var toldLink: SpiralCallLink? = null
    private val heldIdentities = mutableSetOf<String>()
    private var isAnnouncedHeld = false
    private var plan: SubscriptionPlan? = null

    /** The layer last asked of each subscribed video, by publication sid. */
    private val requestedQuality = mutableMapOf<String, VideoQuality>()

    /** Rust's gains as the last look gave them, by publication sid. */
    private var trackGains: Map<String, Float> = emptyMap()

    /** The gain last written, by publication sid, with the track it was written to: a resubscribed one is another track. */
    private val writtenGains = mutableMapOf<String, Pair<RemoteAudioTrack, Float>>()

    /** The side we last turned our camera to: LiveKit's own options say it only once the first frame from there came. */
    private var cameraTurn: Pair<LocalVideoTrack, CameraPosition>? = null

    /** Remote publications whose cryptor last reported a failure: sid to identity (W7 § 4.7). */
    private val failingTracks = mutableMapOf<String, String>()

    /** Our own publications whose cryptor last reported a failure, by sid: logged, and in the snapshot. */
    private val ownFailingTracks = mutableSetOf<String>()

    /**
     * Remote tracks that have streamed once. LiveKit starts every track PAUSED and drops a stream-state update that comes before
     * the track is attached, so a PAUSED that never followed an ACTIVE is a track still starting, not one the SFU paused: said
     * paused, it would veil a picture that works. By the track itself, so a resubscription starts afresh.
     */
    private val streamedTracks: MutableSet<Track> = Collections.newSetFromMap(IdentityHashMap())

    /** Our microphone and camera, across full reconnects. */
    private val localMedia = LocalMedia(room, scope, isPowerSaveMode)

    /** Set first by [release]: what is still buffered drains to nothing. */
    private var isReleased = false

    private val listeners = scope.launch(callbackDispatcher) {
        launch {
            room.state.collect {
                localMedia.onRoomState(it)
                inbox.trySend(Signal.Look)
            }
        }
        launch { room.isResuming.collect { inbox.trySend(Signal.Look) } }
        launch {
            room.events.collect { event ->
                if (event is RoomEvent.Disconnected) lastDisconnectReason.set(event.reason)
                inbox.trySend(Signal.Event(event, isDuringConnect = isConnecting))
            }
        }
    }

    override val events: Flow<TransportEvent> = inbox.receiveAsFlow().mapNotNull(::handle)

    override fun snapshot(): TransportSnapshot {
        val linkBefore = roomLink()
        val remotes = room.remoteParticipants.mapNotNull { participant -> participant.identity?.value?.let { it to participant } }
        val publications = remotes.flatMap { (identity, participant) ->
            participant.trackPublications.values.filterIsInstance<RemoteTrackPublication>().map { identity to it }
        }
        // A publication that went takes its failure with it
        failingTracks.keys.retainAll(publications.map { (_, publication) -> publication.sid }.toSet())
        // A track that went, or was replaced by a resubscription, is forgotten; one streaming now is remembered
        val tracks = publications.mapNotNull { (_, publication) -> publication.track }
        streamedTracks.retainAll(Collections.newSetFromMap(IdentityHashMap<Track, Boolean>()).apply { addAll(tracks) })
        tracks.filter { it.streamState == Track.StreamState.ACTIVE }.forEach(streamedTracks::add)
        val local = room.localParticipant
        ownFailingTracks.retainAll(local.trackPublications.keys)
        // LiveKit says the link is down before it empties its roster, in its own thread: read on both sides of the roster, a link that went
        // meanwhile is told with the people it took
        val toldLink = if (linkBefore == SpiralCallLink.Up) roomLink() else linkBefore
        this.toldLink = toldLink
        return TransportSnapshot(
            link = toldLink,
            localIdentity = local.identity?.value,
            participants = remotes.map { (identity, participant) -> participant.toTransport(identity, isOnHold = identity in heldIdentities) },
            tracks = publications.mapNotNull { (identity, publication) -> publication.toTransport(identity, streamedTracks) },
            identitiesWithEncryptionFailure = failingTracks.values.toSet(),
            isLocalEncryptionFailing = ownFailingTracks.isNotEmpty(),
            isLocalSpeaking = local.isSpeaking,
            localQuality = local.connectionQuality.toCore(),
            isMicrophoneEnabled = local.isMicrophoneEnabled,
            isCameraEnabled = local.isCameraEnabled,
            isFrontCamera = ownCamera()?.let { position(it) != CameraPosition.BACK } ?: true,
        )
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException", "ThrowsCount")
    override suspend fun connect(credentials: SpiralRtcCredentials) {
        // Fail closed (K1–K3 § 2): every peer looks our keys up by this name
        if (credentials.identity != ownIdentity) throw TransportException.ConnectionFailed("credentials_identity")
        heldIdentities.clear()
        requestedQuality.clear()
        trackGains = emptyMap()
        writtenGains.clear()
        // A new connection: none of the old one's publications, and nothing asked of it yet
        localMedia.startConnection()
        lastDisconnectReason.set(null)
        isConnecting = true
        try {
            room.connect(credentials.url, credentials.token, spiralConnectOptions())
        } catch (e: CancellationException) {
            // Ours: the caller gave up, rethrown. Else LiveKit's: the room's scope was cancelled because it left the room
            currentCoroutineContext().ensureActive()
            throw if (lastDisconnectReason.get() == DisconnectReason.ROOM_DELETED) {
                TransportException.RoomNotFound("room_deleted")
            } else {
                TransportException.ConnectionFailed("cancelled")
            }
        } catch (e: RoomException.ConnectException) {
            // From the validate endpoint: the SFU doesn't know the room yet (bug B3)
            throw if (e.statusCode == HTTP_NOT_FOUND) {
                TransportException.RoomNotFound("not_found")
            } else {
                TransportException.ConnectionFailed("connect_${e.statusCode}")
            }
        } catch (e: Exception) {
            // IllegalStateException: the room wasn't disconnected
            throw TransportException.ConnectionFailed(e.javaClass.simpleName)
        } finally {
            isConnecting = false
        }
        if (room.localParticipant.identity?.value != ownIdentity) {
            disconnect()
            throw TransportException.ConnectionFailed("livekit_identity")
        }
        // Connected from here: a reconnect that begins before the room's state was first read is still a change
        link = LinkState.CONNECTED
        inbox.trySend(Signal.Look)
    }

    override suspend fun disconnect() {
        localMedia.forget()
        withContext(ioDispatcher) { room.disconnect() }
    }

    override suspend fun setMicrophone(enabled: Boolean) = localMedia.setMicrophone(enabled)

    override fun silenceMicrophone() = localMedia.silenceMicrophone()

    override suspend fun setCamera(enabled: Boolean) = localMedia.setCamera(enabled)

    override fun video(identity: String, trackId: String, isLocal: Boolean): CallVideo? {
        val track = if (isLocal) {
            room.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track
        } else {
            room.remoteParticipants.firstOrNull { it.identity?.value == identity }?.trackPublications?.get(trackId)?.track
        }
        return (track as? VideoTrack)?.let { video -> CallVideo(video, { room.initVideoRenderer(it) }, { room.initVideoRenderer(it) }) }
    }

    /** To the other side, front or back: by position, so the side we turned to is the one our picture is mirrored by. */
    override suspend fun switchCamera() {
        val camera = ownCamera() ?: return
        val side = if (position(camera) == CameraPosition.BACK) CameraPosition.FRONT else CameraPosition.BACK
        camera.switchCamera(position = side)
        cameraTurn = camera to side
    }

    private fun ownCamera() = room.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack

    private fun position(camera: LocalVideoTrack) = cameraTurn?.takeIf { it.first === camera }?.second ?: camera.options.position

    override fun installKey(key: SpiralRtcKey): Boolean {
        val keys = keys ?: run {
            Timber.w("A media key for an unencrypted call, ignored")
            return true
        }
        return keys.install(key.participantIdentity, key.index, key.key)
    }

    override fun moveSenders(index: Int) {
        val keys = keys ?: return
        // In this order (K1–K3 § 2): a sender made from now on starts at the index, then those that exist move to it
        keys.moveSender(index)
        room.e2eeManager?.setSenderKeyIndex(index)
    }

    override suspend fun applySubscriptions(plan: SubscriptionPlan): Boolean {
        this.plan = plan
        val publications = remotePublications()
        requestedQuality.keys.retainAll(publications.map { (_, publication) -> publication.sid }.toSet())
        val videoCount = subscribedVideoCount(plan, publications)
        var isApplied = true
        for ((identity, publication) in publications) {
            val wants = allows(plan, identity, publication)
            // Only where it changes something: each call is a request to the server
            if (publication.isDesired != wants) publication.setSubscribed(wants)
            // Subscribed turns true when the track arrives; a track not allowed to us counts as done
            if (publication.subscribed != wants && publication.subscriptionAllowed) isApplied = false
            if (wants && publication.kind == Track.Kind.VIDEO && publication.subscribed) {
                val quality = videoQuality(identity, plan.stagedVideoIdentities, videoCount).toLiveKit()
                if (requestedQuality[publication.sid] != quality) askQuality(publication, quality)
            }
        }
        return isApplied
    }

    override fun setTrackGains(gains: Map<String, Float>) {
        trackGains = gains
        writeGains()
    }

    /**
     * Each remote audio track's gain, written where that track object doesn't have it yet. At once and with no ramp: Rust's gain is static.
     * A write that throws isn't remembered, so the next change of the call tries it again and nobody stays quiet for it.
     */
    private fun writeGains() {
        if (isReleased) return
        val tracks = remotePublications().mapNotNull { (_, publication) -> (publication.track as? RemoteAudioTrack)?.let { publication.sid to it } }
        writtenGains.keys.retainAll(tracks.map { (sid, _) -> sid }.toSet())
        // One newer than the last look has no gain yet: the event that brought it is a look too
        for ((sid, track) in tracks) trackGains[sid]?.let { writeGain(sid, track, it) }
    }

    private fun writeGain(sid: String, track: RemoteAudioTrack, gain: Float) {
        val written = writtenGains[sid]
        if (written?.first === track && written.second == gain) return
        runCatchingExceptions { track.setVolume(gain.toDouble()) }
            .onSuccess {
                writtenGains[sid] = track to gain
                // Neither the identity nor the name, which carry who speaks and in what language
                Timber.i("Track %s plays at gain %s", sid, gain)
            }
            .onFailure { Timber.w("Track %s didn't take gain %s: %s", sid, gain, it.javaClass.simpleName) }
    }

    override suspend fun announceHold(held: Boolean) {
        isAnnouncedHeld = held
        sendHold(held)
    }

    /** LiveKit's own state alone, which any thread may read: nothing of this transport's. A released room is no more connected. */
    override fun voiceLevel(identity: String): Double {
        if (roomLink() != SpiralCallLink.Up) return 0.0
        val local = room.localParticipant
        val participant = if (local.identity?.value == identity) local else room.remoteParticipants.firstOrNull { it.identity?.value == identity }
        return participant?.voiceLevel() ?: 0.0
    }

    override suspend fun release() {
        isReleased = true
        localMedia.release()
        listeners.cancel()
        inbox.close()
        // Both happen even when the caller gives up: a native provider left open is a leak, and freed early a crash
        try {
            withContext(NonCancellable + ioDispatcher) { room.release() }
        } finally {
            // After the room, even one that failed to be freed: a cryptor may use the native provider until then
            keys?.close()
        }
    }

    private fun handle(signal: Signal): TransportEvent? {
        if (isReleased) return null
        // A full reconnect LiveKit began is opened before anything that follows it is read
        localMedia.sync()
        return when (signal) {
            // A link that went and came back before this was read is no change to tell, but the last snapshot may say it is down
            Signal.Look -> linkChange() ?: TransportEvent.Changed.takeIf { toldLink != null && toldLink != roomLink() }
            is Signal.Event -> onRoomEvent(signal.event, signal.isDuringConnect)
        }
    }

    private fun roomLink(): SpiralCallLink = when (room.state.value) {
        Room.State.RECONNECTING -> SpiralCallLink.Reconnecting
        Room.State.CONNECTED -> if (room.isResuming.value) SpiralCallLink.Reconnecting else SpiralCallLink.Up
        // For a new connection after a drop too, as LiveKit has it: Rust tells them apart
        Room.State.CONNECTING, Room.State.DISCONNECTED -> SpiralCallLink.Connecting
    }

    /**
     * The link as the room says it is now. Only a change is an event; a connect from nothing isn't one, nor is a reconnect
     * whose connected state before it wasn't seen.
     */
    private fun linkChange(): TransportEvent? {
        val now = when (roomLink()) {
            SpiralCallLink.Up -> LinkState.CONNECTED
            SpiralCallLink.Reconnecting -> LinkState.RECONNECTING
            SpiralCallLink.Connecting -> null
        }
        val before = link
        link = if (before == null && now == LinkState.RECONNECTING) null else now
        return link?.takeIf { before != null && it != before }?.let(TransportEvent::Connection)
    }

    private fun onRoomEvent(event: RoomEvent, isDuringConnect: Boolean): TransportEvent? = when (event) {
        is RoomEvent.Disconnected -> onDisconnected(event.reason, isDuringConnect)
        is RoomEvent.Reconnected -> {
            onFullReconnect()
            TransportEvent.Changed
        }
        is RoomEvent.ParticipantConnected -> {
            // A late joiner never saw our hold
            if (isAnnouncedHeld) resendHold()
            TransportEvent.Changed
        }
        is RoomEvent.ParticipantDisconnected -> {
            event.participant.identity?.value?.let(heldIdentities::remove)
            TransportEvent.Changed
        }
        is RoomEvent.DataReceived -> onData(event)
        is RoomEvent.TrackE2EEStateEvent -> onEncryptionState(event)
        is RoomEvent.TrackSubscribed -> {
            (event.publication as? RemoteTrackPublication)?.let { askQualityAgain(event.participant, it) }
            // Before the session looks again: a new track may come with the volume of the one its receiver had before
            writeGains()
            TransportEvent.Changed
        }
        is RoomEvent.TrackPublicationFailed -> {
            localMedia.onLocalEvent(event)
            null
        }
        is RoomEvent.TrackStreamStateChanged -> {
            // Kept here too: a pause right after it would otherwise hide that the track once streamed
            if (event.streamState == Track.StreamState.ACTIVE) event.trackPublication.track?.let(streamedTracks::add)
            if (event.isLocal()) localMedia.onLocalEvent(event)
            TransportEvent.Changed
        }
        is RoomEvent.Reconnecting,
        is RoomEvent.TrackPublished,
        is RoomEvent.TrackUnsubscribed,
        is RoomEvent.TrackSubscriptionFailed,
        is RoomEvent.TrackUnpublished,
        is RoomEvent.TrackMuted,
        is RoomEvent.TrackUnmuted,
        is RoomEvent.ActiveSpeakersChanged,
        is RoomEvent.ParticipantAttributesChanged,
        is RoomEvent.ConnectionQualityChanged -> {
            if (event.isLocal()) localMedia.onLocalEvent(event)
            TransportEvent.Changed
        }
        // FailedToConnect: the connect's throw owns it. Connected: the state says it. The rest show nothing we read
        else -> null
    }

    private fun onDisconnected(reason: DisconnectReason, isDuringConnect: Boolean): TransportEvent? {
        // Unless a new connect has begun since: its publications aren't this disconnect's
        if (room.state.value == Room.State.DISCONNECTED) localMedia.forget()
        return disconnectEvent(reason, isDuringConnect)
    }

    private fun disconnectEvent(reason: DisconnectReason, isDuringConnect: Boolean): TransportEvent? = when {
        // Ours: a hang-up, or a late connect putting itself back
        reason == DisconnectReason.CLIENT_INITIATED -> null
        // It comes with every failed connect, and so does the connect's own failure
        reason == DisconnectReason.JOIN_FAILURE -> null
        isDuringConnect -> null
        else -> TransportEvent.Lost(reason.name)
    }

    /**
     * After a full reconnect (a resume posts no event): what peers said meanwhile was dropped and nobody re-announces to us;
     * every publication is new, so the layers are asked again. Our microphone and camera converge once LiveKit's own
     * republish is over ([LocalMedia]).
     */
    private fun onFullReconnect() {
        heldIdentities.clear()
        if (isAnnouncedHeld) resendHold()
        requestedQuality.clear()
        localMedia.onReconnected()
    }

    /** The sender is whoever LiveKit says: the payload names nobody, so a peer can only mark itself. Agents never hold. */
    private fun onData(event: RoomEvent.DataReceived): TransportEvent? {
        if (event.topic != HOLD_TOPIC) return null
        val sender = event.participant?.takeIf { it.kind != Participant.Kind.AGENT } ?: return null
        val identity = sender.identity?.value ?: return null
        val isHeld = HoldMessage.decode(event.data) ?: return null
        if (isHeld) heldIdentities += identity else heldIdentities -= identity
        return TransportEvent.Changed
    }

    private fun onEncryptionState(event: RoomEvent.TrackE2EEStateEvent): TransportEvent? {
        val sid = event.publication.sid
        if (event.participant is LocalParticipant) return onOwnEncryptionState(sid, event.publication.kind, event.state)
        val identity = (event.participant as? RemoteParticipant)?.identity?.value ?: return null
        if (event.state in HEALTHY_STATES) failingTracks.remove(sid) else failingTracks[sid] = identity
        return TransportEvent.Changed
    }

    /** Our own sender: nobody hears us while it fails. Logged by kind and state only. */
    private fun onOwnEncryptionState(sid: String, kind: Track.Kind, state: E2EEState): TransportEvent? {
        val isFailing = state !in HEALTHY_STATES
        val isChanged = if (isFailing) ownFailingTracks.add(sid) else ownFailingTracks.remove(sid)
        if (!isChanged) return null
        if (isFailing) Timber.w("Our %s sender's cryptor reports %s", kind, state) else Timber.i("Our %s sender's cryptor is healthy again", kind)
        return TransportEvent.Changed
    }

    /** A re-subscription starts over on the server, while LiveKit still remembers the layer it last asked for (W7 § 4.5). */
    private fun askQualityAgain(participant: RemoteParticipant, publication: RemoteTrackPublication) {
        val plan = plan ?: return
        val identity = participant.identity?.value ?: return
        if (publication.kind != Track.Kind.VIDEO || !allows(plan, identity, publication)) return
        val quality = videoQuality(identity, plan.stagedVideoIdentities, subscribedVideoCount(plan, remotePublications()))
        askQuality(publication, quality.toLiveKit())
    }

    /** Another layer first: LiveKit ignores the one it remembers, and its 100 ms debounce sends only the last. */
    private fun askQuality(publication: RemoteTrackPublication, quality: VideoQuality) {
        publication.setVideoQuality(if (quality == VideoQuality.LOW) VideoQuality.MEDIUM else VideoQuality.LOW)
        publication.setVideoQuality(quality)
        requestedQuality[publication.sid] = quality
    }

    private fun remotePublications(): List<Pair<String, RemoteTrackPublication>> = room.remoteParticipants.flatMap { participant ->
        val identity = participant.identity?.value ?: return@flatMap emptyList()
        participant.trackPublications.values
            .filterIsInstance<RemoteTrackPublication>()
            .filter { it.kind == Track.Kind.AUDIO || it.kind == Track.Kind.VIDEO }
            .map { identity to it }
    }

    /** Video publications the plan subscribes, not identities: an audio-only agent has no tile (iOS audit C7). */
    private fun subscribedVideoCount(plan: SubscriptionPlan, publications: List<Pair<String, RemoteTrackPublication>>) =
        publications.count { (identity, publication) -> publication.kind == Track.Kind.VIDEO && allows(plan, identity, publication) }

    /**
     * Whether the walk subscribes [publication]: the plan wants it, and Rust doesn't refuse it as unencrypted media in this call. An
     * encrypted call plays encrypted media only, read against the track itself rather than the plan's list (iOS `isUnencrypted`).
     */
    private fun allows(plan: SubscriptionPlan, identity: String, publication: RemoteTrackPublication): Boolean =
        plan.wants(identity, publication) && !isMediaUnencrypted(isDeclaredEncrypted { publication.encryptionType })

    private fun resendHold() {
        if (isReleased) return
        scope.launch { if (isAnnouncedHeld && !isReleased) sendHold(true) }
    }

    private suspend fun sendHold(held: Boolean) {
        runCatchingExceptions {
            room.localParticipant.publishData(HoldMessage.encode(held), DataPublishReliability.RELIABLE, HOLD_TOPIC).getOrThrow()
        }.onFailure {
            // The muted microphone underneath still tells the peers something; the label is the courtesy that didn't land
            Timber.w("Could not announce hold=%s: %s", held, it.javaClass.simpleName)
        }
    }

    companion object {
        /** What this phone's encoders allow, read once: LiveKit's hardware factory, with LiveKit's own flags; VP8 if it can't say. */
        private val videoCodec by lazy {
            publishedVideoCodec(encoderCodecs { HardwareVideoEncoderFactory(null, true, false).supportedCodecs.map { it.name } })
        }

        /** The names [read] gives; none when they can't be read, a library or class missing included (a LinkageError). */
        @Suppress("TooGenericExceptionCaught")
        internal fun encoderCodecs(read: () -> List<String>): List<String> = try {
            read()
        } catch (e: LinkageError) {
            Timber.w("The video encoders couldn't be read: %s: %s", e.javaClass.simpleName, e.message)
            emptyList()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Timber.w("The video encoders couldn't be read: %s: %s", e.javaClass.simpleName, e.message)
            emptyList()
        }

        internal const val HOLD_TOPIC = "spiral.hold"
        private val HEALTHY_STATES = setOf(E2EEState.NEW, E2EEState.OK, E2EEState.KEY_RATCHETED)
        private const val HTTP_NOT_FOUND = 404

        /**
         * LiveKit first: the key provider's native half is WebRTC's, whose library LiveKit loads (K1: without it the first
         * join crashed). Made before the MatrixRTC join, so the first own key, which arrives inside it, has a place to go.
         *
         * @param context any: the application's is kept.
         * @param ownIdentity the MatrixRTC session's: our keys are installed, and looked up by every peer, under it.
         * @param encryptMedia the room is encrypted: without it there are no keys at all.
         * @param scope the call's work scope, on the session's dispatcher; it must outlive the call's screen.
         * @param isMediaUnencrypted Rust's rule for this call, of a track declared encrypted or not.
         */
        fun create(
            context: Context,
            ownIdentity: String,
            encryptMedia: Boolean,
            scope: CoroutineScope,
            isMediaUnencrypted: (isTrackEncrypted: Boolean) -> Boolean,
        ): LiveKitCallTransport {
            val appContext = context.applicationContext
            LiveKit.init(appContext)
            val keys = if (encryptMedia) SpiralKeyProvider(ownIdentity) else null
            val room = LiveKit.create(appContext, spiralRoomOptions(keys, videoCodec), spiralLiveKitOverrides())
            val power = appContext.getSystemService(PowerManager::class.java)
            return LiveKitCallTransport(
                room = LiveKitRoomAdapter(room),
                ownIdentity = ownIdentity,
                keys = keys,
                scope = scope,
                ioDispatcher = Dispatchers.IO,
                isPowerSaveMode = { power?.isPowerSaveMode == true },
                isMediaUnencrypted = isMediaUnencrypted,
            )
        }
    }
}

/** `spiral.hold`'s payload, as the iPhone writes it (W7 § 5.4). */
internal object HoldMessage {
    fun encode(held: Boolean): ByteArray = """{"held":$held}""".toByteArray()

    /** Null for anything else: undecodable is ignored. */
    fun decode(data: ByteArray): Boolean? = runCatchingExceptions {
        val held = (Json.parseToJsonElement(data.decodeToString(throwOnInvalidSequence = true)) as? JsonObject)?.get("held")
        (held as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    }.getOrNull()
}

/** A level the SFU said before the mute stands until its next word, so what is muted is asked of the publications. */
private fun Participant.voiceLevel(): Double {
    if (!isSpeaking || trackPublications.values.none { it.kind == Track.Kind.AUDIO && !it.muted }) return 0.0
    val level = audioLevel.toDouble()
    return if (level.isFinite()) level.coerceIn(0.0, 1.0) else 0.0
}

private fun SubscriptionPlan.wants(identity: String, publication: RemoteTrackPublication): Boolean =
    identity in authorizedIdentities &&
        !isTrackExcluded(identity, publication.name, publication.kind.toCore() ?: CoreKind.AUDIO, publication.sid)

private fun RemoteParticipant.toTransport(identity: String, isOnHold: Boolean) = TransportParticipant(
    identity = identity,
    isSpeaking = isSpeaking,
    isAudioEnabled = isMicrophoneEnabled,
    isAgent = kind == Participant.Kind.AGENT,
    isCameraEnabled = isCameraEnabled,
    isOnHold = isOnHold,
    connectionQuality = connectionQuality.toCore(),
    attributes = attributes,
)

private fun RemoteTrackPublication.toTransport(identity: String, streamed: Set<Track>): TransportTrack? {
    val kind = kind.toCore() ?: return null
    return TransportTrack(
        identity = identity,
        name = name,
        isSubscribed = subscribed,
        kind = kind,
        trackId = sid,
        source = source.toCore(),
        isMuted = muted,
        // Paused by the SFU only after it streamed once: LiveKit's first PAUSED is a track still starting
        isStreamPaused = track?.let { it.streamState == Track.StreamState.PAUSED && it in streamed } == true,
        // What its publisher declared; Rust decides what that means for the call (`spiral_call_media_is_unencrypted`)
        isEncrypted = isDeclaredEncrypted { encryptionType },
    )
}

/**
 * Whether the publisher declared the track encrypted (LiveKit's `encryptionType`), compared with LiveKit's own constant `NONE`, never by
 * name, which R8 may rename. A newer kind LiveKit doesn't know (`UNRECOGNIZED`) is encrypted, as on iOS (`!= .none`). A value that can't
 * be read is not: Rust then keeps the track out and the call says it is waiting for keys, rather than letting through media it can't vouch
 * for.
 */
internal fun isDeclaredEncrypted(read: () -> LivekitModels.Encryption.Type?): Boolean {
    val type = runCatchingExceptions { read() }.getOrElse {
        Timber.w("A track's declared encryption couldn't be read: ${it.javaClass.simpleName}")
        null
    }
    return type != null && type != LivekitModels.Encryption.Type.NONE
}

private fun Track.Kind.toCore(): CoreKind? = when (this) {
    Track.Kind.AUDIO -> CoreKind.AUDIO
    Track.Kind.VIDEO -> CoreKind.VIDEO
    Track.Kind.UNRECOGNIZED -> null
}

private fun Track.Source.toCore(): CoreSource = when (this) {
    Track.Source.MICROPHONE -> CoreSource.MICROPHONE
    Track.Source.CAMERA -> CoreSource.CAMERA
    Track.Source.SCREEN_SHARE -> CoreSource.SCREEN_SHARE_VIDEO
    Track.Source.SCREEN_SHARE_AUDIO -> CoreSource.SCREEN_SHARE_AUDIO
    Track.Source.UNKNOWN -> CoreSource.UNKNOWN
}

private fun LiveKitQuality.toCore(): CoreQuality = when (this) {
    LiveKitQuality.EXCELLENT -> CoreQuality.EXCELLENT
    LiveKitQuality.GOOD -> CoreQuality.GOOD
    LiveKitQuality.POOR -> CoreQuality.POOR
    LiveKitQuality.LOST -> CoreQuality.LOST
    LiveKitQuality.UNKNOWN -> CoreQuality.UNKNOWN
}

private fun CoreVideoQuality.toLiveKit(): VideoQuality = when (this) {
    CoreVideoQuality.LOW -> VideoQuality.LOW
    CoreVideoQuality.MEDIUM -> VideoQuality.MEDIUM
    CoreVideoQuality.HIGH -> VideoQuality.HIGH
}
