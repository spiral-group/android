/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import io.element.android.features.spiralcall.core.ConnectionQuality
import io.element.android.features.spiralcall.core.SubscriptionPlan
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import kotlinx.coroutines.flow.Flow

/**
 * One call's media connection (K1–K3 § 4.2, iOS `NativeCallTransport`). Nothing above it imports LiveKit.
 *
 * Confined to the session's dispatcher: every method but [voiceLevel] is called there, and [events] is collected there, by one collector.
 */
interface CallTransport {
    /** One ordered stream for the transport's life; nothing is lost. One collector. */
    val events: Flow<TransportEvent>

    /** Read whole on every input write. Cheap: no call into the RTC thread. */
    fun snapshot(): TransportSnapshot

    /**
     * Connects with no auto-subscription. Forgets the peers' holds and the quality asked of each publication.
     *
     * @throws TransportException.RoomNotFound the SFU doesn't know the room (yet): fresh credentials and one more try (bug B3).
     * @throws TransportException.ConnectionFailed anything else, including credentials or a connection that name another
     * identity than ours: every peer would look our keys up by the wrong name.
     */
    suspend fun connect(credentials: SpiralRtcCredentials)

    /** Ours: no [TransportEvent.Lost] follows. Hops to an IO thread itself (LiveKit blocks the caller). */
    suspend fun disconnect()

    /**
     * Reads back the engine, not the request. A microphone with no publication (the first time, after a rejoin, or after
     * LiveKit dropped it in a full reconnect) is published, muted when [enabled] is false: a muted microphone stays published.
     * From the start of a full reconnect until LiveKit's own republish is over, only the wish is kept (a mute silences the
     * track at once) and the transport applies it afterwards. With no room (before [connect], after a drop) nothing is
     * applied, and [connect] forgets every wish: the session sets the microphone again after it. An "on" that throws leaves
     * no wish behind, so nothing turns the microphone on later; an "off" that throws stays wished, and is applied when it can be.
     *
     * @throws TransportException.MicrophoneUnavailable a failed publish or mute, or no permission.
     */
    suspend fun setMicrophone(enabled: Boolean)

    /**
     * Our microphone silent here and now, without the network or any lock: a hold for another call is silent before that call
     * resumes (W7 § 8.4), however long its mute's publish takes. An "on" still under way stays silent. Never throws.
     */
    fun silenceMicrophone()

    /**
     * As [setMicrophone] across a reconnect and with no room; an "off" meanwhile stops the capture at once. One ask after another: the last
     * one stands.
     *
     * @throws TransportException.CameraUnavailable a failed publish or mute, or no permission.
     */
    suspend fun setCamera(enabled: Boolean)

    suspend fun switchCamera()

    /**
     * Installs [key] at its index without moving a sender. In an unencrypted call it is ignored, with a warning.
     *
     * @return false when the key couldn't be installed: frames under it can't be read, and for our own key the call can't go on.
     */
    fun installKey(key: SpiralRtcKey): Boolean

    /** Moves our senders, those to come and those that exist, to [index]. Only after [installKey] put our key there. */
    fun moveSenders(index: Int)

    /**
     * Walks every publication once towards [plan]: subscribes what it allows, unsubscribes the rest, asks for each video's
     * layer. Calls LiveKit only where it would change something, so a retry sends nothing twice.
     *
     * @return true when every publication reports what the plan wants (or isn't allowed to us); a subscription asked for
     * normally reports only once its track arrives, so the first walk after one is false and a retry settles it. A plan
     * applied before a full reconnect is void after it: every publication comes back unsubscribed, so the session walks again
     * when the link is [LinkState.CONNECTED] after [LinkState.RECONNECTING], even with an equal plan.
     */
    suspend fun applySubscriptions(plan: SubscriptionPlan): Boolean

    /**
     * How loud each remote audio track plays from now on, by its publication's SID (Rust's `spiral_call_listening`): written as given to
     * every track that is here, and to each new track object of those SIDs as it arrives. A track of another SID waits for the next call.
     */
    fun setTrackGains(gains: Map<String, Float>)

    /** Tells the peers we are held, or no longer are; re-sent while held to whoever joins and after a full reconnect. */
    suspend fun announceHold(held: Boolean)

    /** The video [identity] publishes under [trackId], or our own camera when [isLocal]; null when there is none to draw. */
    fun video(identity: String, trackId: String, isLocal: Boolean): CallVideo?

    /**
     * How loud [identity] speaks at this moment, 0..1, ours or a peer's, as the SFU says it (iOS `NativeCallVoiceLevelReading`): a new
     * value about every 400 ms, 0 between utterances. 0 too for one who isn't here, sends no unmuted audio, or while the link isn't up:
     * LiveKit keeps the last value it heard then. A gain or a track we don't play changes nothing. No event tells of it.
     *
     * From any thread, several times a second: the one member that isn't bound to the session's dispatcher.
     */
    fun voiceLevel(identity: String): Double

    /** Once the call is over: frees the room on an IO thread, then the keys. The transport can't connect again. */
    suspend fun release()
}

sealed interface TransportEvent {
    /** Anything the snapshot shows has changed. Conflated by the receiver. */
    data object Changed : TransportEvent

    /** The link went bad or came back: only real changes, and never for the first connect. */
    data class Connection(val state: LinkState) : TransportEvent

    /** A hard drop: the room was left by the server, not by us nor by a failed connect. [reason] is LiveKit's, for the log. */
    data class Lost(val reason: String) : TransportEvent
}

/** A full reconnect or a resume is [RECONNECTING]; iPhone says «Reconnecting…» for both. */
enum class LinkState { CONNECTED, RECONNECTING }

/**
 * What the transport knows now (iOS's transport properties, read at once). Remote only in [participants] and [tracks].
 */
data class TransportSnapshot(
    /**
     * LiveKit's state as it is, never fresher than [participants]: whoever the snapshot no longer has while it says [SpiralCallLink.Up] left
     * with the link up. An [TransportEvent.Connection] on its way in the inbox comes after it.
     */
    val link: SpiralCallLink,
    val localIdentity: String?,
    val participants: List<TransportParticipant>,
    val tracks: List<TransportTrack>,
    /** Some live track of theirs stopped encrypting or decrypting (W7 § 4.7): presentation only. */
    val identitiesWithEncryptionFailure: Set<String>,
    /** Our own sender's cryptor reports a failure: nobody hears or sees us until it heals. */
    val isLocalEncryptionFailing: Boolean,
    val isLocalSpeaking: Boolean,
    val localQuality: ConnectionQuality,
    val isMicrophoneEnabled: Boolean,
    val isCameraEnabled: Boolean,
    /** Our camera faces us: our own picture is drawn mirrored, as a mirror would show us (W7 § 9); the back camera isn't. */
    val isFrontCamera: Boolean,
)

/**
 * Why a transport step failed (iOS `NativeCallTransportError`). No message and no cause: LiveKit's may carry the signalling
 * URL, and the URL the token. [what] is the failure's type, for the log.
 */
sealed class TransportException(val what: String) : Exception() {
    class RoomNotFound(what: String) : TransportException(what)
    class ConnectionFailed(what: String) : TransportException(what)
    class MicrophoneUnavailable(what: String) : TransportException(what)
    class CameraUnavailable(what: String) : TransportException(what)

    override val message: String get() = "${javaClass.simpleName}($what)"
}
