/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.room.Room
import io.livekit.android.room.participant.AudioTrackPublishOptions
import io.livekit.android.room.participant.LocalParticipant
import io.livekit.android.room.track.LocalAudioTrack
import io.livekit.android.room.track.LocalTrackPublication
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Our microphone and camera across full reconnects (K1–K3 § 0.6), for [LiveKitCallTransport]; confined to the session's
 * dispatcher like it.
 *
 * When LiveKit begins a full reconnect it sets our publications aside, and once connected again it republishes, one after
 * another, those that were live and skips the muted (`LocalParticipant.prepareForFullReconnect`, `republishTracks`). A publish
 * of ours while that runs fights it over the same track: LiveKit refuses the second publish and stops the track, or a second
 * sender displaces the prepared cryptor (§ 0.4). So from the moment the reconnect begins until LiveKit has reported each
 * republish (or a deadline passed), what the person asks is only kept, a mute silenced at once without touching any
 * publication; then each source is brought to what was last asked, published or muted, and looked at again a few times.
 */
internal class LocalMedia(
    private val room: LiveKitRoom,
    private val scope: CoroutineScope,
    private val isPowerSaveMode: () -> Boolean,
) {
    /** Full reconnects LiveKit began: counted where LiveKit sets its state to RECONNECTING, by [onRoomState]. */
    private val reconnectsBegun = AtomicInteger(0)

    /** Our publications as LiveKit had them when it last began a full reconnect, read there: what it will republish. */
    private val liveAtReconnect = AtomicReference<Map<Track.Source, Boolean>>(emptyMap())
    private var reconnectsSeen = 0

    /** A full reconnect is open: LiveKit has set our publications aside, and its `Reconnected` isn't handled yet. */
    private var isReconnectOpen = false

    /** What the person last asked of each source on this connection; absent until the session sets it. */
    private val wanted = mutableMapOf<Track.Source, Boolean>()

    /** Each publication of ours as last known: true live, false muted; absent when there is none. */
    private val published = mutableMapOf<Track.Source, Boolean>()

    /** What LiveKit republishes itself and hasn't reported yet. */
    private val republishing = MutableStateFlow<Set<Track.Source>>(emptySet())

    /** One per source: an "off" of one never waits for the other's publish. */
    private val locks = SOURCES.associateWith { Mutex() }
    private val converges = mutableMapOf<Track.Source, Job>()

    // Read by [silenceMicrophone], the one call that may come from any thread: seen at once there
    @Volatile
    private var microphoneTrack: LocalAudioTrack? = null

    /**
     * The microphone's latest ask, set the moment it is asked, before any lock: an "on" still under way when an "off" is asked
     * (a resume, then a hold for another call) never turns the capture back on behind it. Under [captureLock], with every
     * capture it decides: [silenceMicrophone] may come from any thread, and an "on" deciding meanwhile can't undo its "off".
     */
    private var latestMicrophoneAsk: Boolean? = null
    private val captureLock = Any()
    private var cameraTrack: LocalVideoTrack? = null

    /** The camera's latest ask, set before any lock: an "on" that waited its turn doesn't start the capture behind an "off". */
    private var latestCameraAsk: Boolean? = null

    /** Our publications that went, as LiveKit reports them: its republish may take one of ours late ([startConverges]). */
    private val unpublished = MutableSharedFlow<Track.Source>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** We stopped the camera's capture ourselves: an "on" afterwards starts it again. */
    private var isCaptureStopped = false
    private var isReleased = false

    /**
     * Where LiveKit sets its state, at once and in its own thread. RECONNECTING comes before LiveKit sets our publications
     * aside (`onEngineReconnecting`, then `prepareForFullReconnect`): what is live now is what it will republish.
     */
    fun onRoomState(state: Room.State) {
        if (state != Room.State.RECONNECTING) return
        liveAtReconnect.set(SOURCES.mapNotNull { source -> publication(source)?.let { source to !it.muted } }.toMap())
        reconnectsBegun.incrementAndGet()
    }

    /** Before anything else is read or decided: a reconnect LiveKit began since is opened first. */
    fun sync() {
        val begun = reconnectsBegun.get()
        if (begun == reconnectsSeen) return
        reconnectsSeen = begun
        if (!isReconnectOpen) openReconnect()
    }

    suspend fun setMicrophone(enabled: Boolean) {
        synchronized(captureLock) { latestMicrophoneAsk = enabled }
        // An "off" is heard at once, whatever is under way
        if (!enabled) silenceMicrophone()
        set(MICROPHONE, enabled) { applyMicrophone(enabled) }
    }

    /** The capture silenced here and now, without the network and whatever is under way; what is published follows later. */
    fun silenceMicrophone() = synchronized(captureLock) {
        latestMicrophoneAsk = false
        runCatchingExceptions { microphoneTrack?.enabled = false }
        runCatchingExceptions { (publication(MICROPHONE)?.track as? LocalAudioTrack)?.enabled = false }
        Unit
    }

    /** [track] captures for [enabled] only while the latest ask isn't "off", decided and set in one hold of [captureLock]. */
    private fun capture(track: LocalAudioTrack?, enabled: Boolean) = synchronized(captureLock) {
        track?.enabled = enabled && latestMicrophoneAsk != false
    }

    suspend fun setCamera(enabled: Boolean) {
        latestCameraAsk = enabled
        // Nothing is sent from a camera that doesn't capture, whatever is under way or LiveKit republishes
        if (!enabled) cameraTrack?.let { track -> runCatchingExceptions { track.stopCapture() }.onSuccess { isCaptureStopped = true } }
        set(Track.Source.CAMERA, enabled) { applyCamera(enabled) }
    }

    /**
     * Keeps the wish and applies it unless the source is set aside. An "on" that fails is no wish: the person was told it
     * failed, so nothing turns it on later. An "off" that fails stays wished, so the source is turned off when it can be.
     */
    private suspend fun set(source: Track.Source, enabled: Boolean, apply: suspend () -> Unit) {
        locks.getValue(source).withLock {
            val previous = wanted[source]
            wanted[source] = enabled
            if (isSetAside(source)) return
            try {
                apply()
            } catch (e: TransportException) {
                if (enabled) restore(source, previous)
                throw e
            }
        }
    }

    private fun restore(source: Track.Source, previous: Boolean?) {
        if (previous == null) {
            wanted.remove(source)
        } else {
            wanted[source] = previous
        }
    }

    /** LiveKit's `Reconnected`: its republish runs now. Each source converges once LiveKit is done with it. */
    fun onReconnected() {
        sync()
        // A reconnect whose RECONNECTING state wasn't seen (LiveKit retried within one) is opened here, before anything converges
        if (!isReconnectOpen) openReconnect()
        isReconnectOpen = false
        startConverges()
    }

    /** Our own participant's publication events. */
    fun onLocalEvent(event: RoomEvent) {
        when (event) {
            is RoomEvent.TrackPublished -> {
                val publication = event.publication as? LocalTrackPublication ?: return
                republishing.value -= publication.source
                published[publication.source] = !publication.muted
                when (val track = publication.track) {
                    is LocalAudioTrack -> if (publication.source == MICROPHONE) microphoneTrack = track
                    is LocalVideoTrack -> if (publication.source == Track.Source.CAMERA) cameraTrack = track
                    else -> Unit
                }
            }
            // Ours only, by the track: a screen share's failure is no camera's
            is RoomEvent.TrackPublicationFailed -> sourceOf(event.track)?.let {
                republishing.value -= it
                published.remove(it)
            }
            // The server took it, or muted it: what we knew of it is void
            is RoomEvent.TrackUnpublished -> {
                published.remove(event.publication.source)
                unpublished.tryEmit(event.publication.source)
            }
            is RoomEvent.TrackMuted -> if (event.publication.source in published) published[event.publication.source] = false
            is RoomEvent.TrackUnmuted -> if (event.publication.source in published) published[event.publication.source] = true
            else -> Unit
        }
    }

    /** A new connection: none of the old one's publications, and nothing asked of it yet; the session sets each source. */
    fun startConnection() {
        wanted.clear()
        forget()
    }

    /** The room is gone (a drop, ours): no publication of ours is left, and nothing is republished. */
    fun forget() {
        cancelConverges()
        republishing.value = emptySet()
        published.clear()
        isReconnectOpen = false
        liveAtReconnect.set(emptyMap())
        reconnectsSeen = reconnectsBegun.get()
    }

    fun release() {
        isReleased = true
        cancelConverges()
    }

    private fun openReconnect() {
        isReconnectOpen = true
        cancelConverges()
        // LiveKit's own state when it began, where read; else what we knew, which queued events of ours may lag behind
        val atStart = liveAtReconnect.getAndSet(emptyMap())
        // LiveKit keeps the list of its first reconnect until it has republished it: another one adds to it
        republishing.value += SOURCES.filter { source ->
            val isLive = atStart[source] ?: published[source]
            isLive == true
        }
        published.clear()
    }

    /** No room, a reconnect under way or not yet over, or LiveKit's republish of [source] still to come. */
    private fun isSetAside(source: Track.Source): Boolean {
        sync()
        return room.state.value == Room.State.RECONNECTING ||
            room.state.value == Room.State.DISCONNECTED ||
            isReconnectOpen ||
            source in republishing.value
    }

    /**
     * What LiveKit republishes converges on its own report; what it skips waits for the whole republish, whose loop unpublishes
     * the skipped tracks on its way. LiveKit doesn't report every republish (a track it skips, one already published, a failure
     * posted while not connected), so past its ICE wait and its add-track wait for each track in turn, the wait gives up.
     *
     * With only a muted microphone there is nothing to wait for, and ours is published at once; LiveKit's loop, up to its ICE
     * wait later, takes that very track away again. So until then a publication that goes is brought back as it goes.
     */
    private fun startConverges() {
        if (isReleased) return
        val republished = republishing.value
        val deadline = REPUBLISH_ICE_WAIT + REPUBLISH_DEADLINE_PER_TRACK * republished.size + REPUBLISH_MARGIN
        for (source in SOURCES) {
            converges.remove(source)?.cancel()
            converges[source] = scope.launch {
                val isDone: (Set<Track.Source>) -> Boolean = if (source in republished) {
                    { source !in it }
                } else {
                    { it.isEmpty() }
                }
                if (withTimeoutOrNull(deadline) { republishing.first(isDone) } == null) {
                    Timber.w("LiveKit reported no republish of %s", republishing.value)
                    republishing.value = emptySet()
                }
                launch {
                    withTimeoutOrNull(REPUBLISH_ICE_WAIT + REPUBLISH_MARGIN) {
                        unpublished.filter { it == source }.collect { locks.getValue(source).withLock { applyWish(source) } }
                    }
                }
                for (wait in LOOKS) {
                    delay(wait)
                    locks.getValue(source).withLock { applyWish(source) }
                }
            }
        }
    }

    private fun cancelConverges() {
        converges.values.forEach(Job::cancel)
        converges.clear()
    }

    /** The caller holds the source's lock. */
    private suspend fun applyWish(source: Track.Source) {
        val wish = wanted[source] ?: return
        if (isSetAside(source)) return
        when (source) {
            MICROPHONE -> runCatchingExceptions { applyMicrophone(wish) }
                .onFailure { Timber.w("Could not set the microphone again: %s", (it as? TransportException)?.what) }
            else -> if (isCameraNotAsWished(wish)) {
                runCatchingExceptions { applyCamera(wish) }
                    .onFailure { Timber.w("Could not set the camera again: %s", (it as? TransportException)?.what) }
            }
        }
    }

    /** The camera isn't as [wish] says. Asked only then: LiveKit starts the capture again on every "on". */
    private fun isCameraNotAsWished(wish: Boolean): Boolean {
        val publication = publication(Track.Source.CAMERA) ?: return wish
        return publication.muted == wish || wish && isCaptureStopped
    }

    /**
     * Publishes the microphone with its own call, or sets the publication there is. The caller holds the microphone's lock.
     *
     * LiveKit returns early when the publication already says so, which would leave a track silenced under a live publication
     * (a mute during a reconnect, then LiveKit's republish): the track follows the wish too.
     */
    private suspend fun applyMicrophone(enabled: Boolean) {
        val publication = publication(MICROPHONE)
            // LiveKit may have set it aside since we looked: then the wish waits
            ?: return if (isSetAside(MICROPHONE)) Unit else publishMicrophone(enabled)
        val isSet = runCatchingExceptions { room.localParticipant.setMicrophoneEnabled(enabled) }
            .getOrElse { failMicrophone(it.javaClass.simpleName) }
        if (!isSet) failMicrophone("set_enabled")
        // LiveKit's own unmute turned the track on: an "off" asked meanwhile turns it off again
        runCatchingExceptions { capture(publication.track as? LocalAudioTrack, enabled) }
            .onFailure { failMicrophone(it.javaClass.simpleName) }
        published[MICROPHONE] = enabled
    }

    /**
     * Its own publish call: LiveKit's defaults have no name, and the name is `microphone` (K1–K3 § 0.5). Published muted when
     * [enabled] is false: the agent counts a person by their microphone (W8 § 1.5).
     */
    private suspend fun publishMicrophone(enabled: Boolean) {
        val participant = room.localParticipant
        val isPublished = runCatchingExceptions {
            // SecurityException without the permission
            val track = participant.getOrCreateDefaultAudioTrack()
            microphoneTrack = track
            track.prewarm()
            // LiveKit's start turns the track on: decided after it, or a muted microphone would be heard until its publish lands
            track.start()
            capture(track, enabled)
            participant.publishAudioTrack(track, AudioTrackPublishOptions(name = MICROPHONE_NAME, base = room.audioTrackPublishDefaults))
        }.getOrElse { failMicrophone(it.javaClass.simpleName) }
        if (!isPublished) failMicrophone("publish")
        // The publish request carries no mute
        if (!enabled) publication(MICROPHONE)?.muted = true
        published[MICROPHONE] = enabled
    }

    private fun failMicrophone(what: String): Nothing {
        published.remove(MICROPHONE)
        throw TransportException.MicrophoneUnavailable(what)
    }

    /** The caller holds the camera's lock. */
    private suspend fun applyCamera(enabled: Boolean) {
        // Turned off again while it waited: the "off" behind it does the rest
        if (enabled && latestCameraAsk == false) return
        val participant = room.localParticipant
        // LiveKit may have set it aside since we looked: then the wish waits
        if (publication(Track.Source.CAMERA) == null && isSetAside(Track.Source.CAMERA)) return
        val isSet = runCatchingExceptions {
            if (enabled && publication(Track.Source.CAMERA) == null) {
                // LiveKit takes the capture options only when it makes the track (W7 § 5.3): before the first start, and a rejoin's
                room.videoTrackCaptureDefaults = spiralCameraCapture(isPowerSaveMode())
                // The one LiveKit starts and publishes: known before that, so that an "off" meanwhile stops its capture at once
                cameraTrack = participant.getOrCreateDefaultVideoTrack()
            }
            participant.setCameraEnabled(enabled)
        }.getOrElse { failCamera(it.javaClass.simpleName) }
        if (!isSet) failCamera("set_enabled")
        val publication = publication(Track.Source.CAMERA)
        (publication?.track as? LocalVideoTrack)?.let { cameraTrack = it }
        if (publication != null) published[Track.Source.CAMERA] = enabled else published.remove(Track.Source.CAMERA)
        isCaptureStopped = false
    }

    private fun failCamera(what: String): Nothing {
        published.remove(Track.Source.CAMERA)
        throw TransportException.CameraUnavailable(what)
    }

    private fun publication(source: Track.Source): LocalTrackPublication? = room.localParticipant.getTrackPublication(source)

    private fun sourceOf(track: Track): Track.Source? = when {
        track === microphoneTrack -> MICROPHONE
        track === cameraTrack -> Track.Source.CAMERA
        else -> null
    }

    companion object {
        const val MICROPHONE_NAME = "microphone"
        private val MICROPHONE = Track.Source.MICROPHONE
        private val SOURCES = listOf(Track.Source.MICROPHONE, Track.Source.CAMERA)

        /** LiveKit waits for the publisher's ICE (`MAX_ICE_CONNECT_TIMEOUT_MS`, 20 s) after `Reconnected`, before it republishes. */
        val REPUBLISH_ICE_WAIT = 20.seconds

        /** LiveKit's add-track wait (`RTCEngine.addTrack`, 20 s): a republish it neither reports nor gives up on outlasts it. */
        val REPUBLISH_DEADLINE_PER_TRACK = 20.seconds
        val REPUBLISH_MARGIN = 5.seconds

        /** When the sources are looked at after LiveKit's republish: at once, then 0.5, 1 and 2 s apart. */
        val LOOKS: List<Duration> = listOf(Duration.ZERO, 500.milliseconds, 1.seconds, 2.seconds)
    }
}

/** Our own participant's events: the room's are about everyone. */
internal fun RoomEvent.isLocal(): Boolean = when (this) {
    is RoomEvent.TrackPublished -> participant is LocalParticipant
    is RoomEvent.TrackPublicationFailed -> true
    is RoomEvent.TrackUnpublished -> participant is LocalParticipant
    is RoomEvent.TrackMuted -> participant is LocalParticipant
    is RoomEvent.TrackUnmuted -> participant is LocalParticipant
    else -> false
}
