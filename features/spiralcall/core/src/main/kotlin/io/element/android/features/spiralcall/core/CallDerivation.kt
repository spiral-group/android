/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/** A device in the call by its MatrixRTC membership. [identity]: the one it uses on the SFU. */
data class CallMembership(val userId: String, val deviceId: String, val identity: String)

/** The link quality LiveKit reports. */
enum class ConnectionQuality {
    UNKNOWN,
    EXCELLENT,
    GOOD,
    POOR,
    LOST;

    /** How many of the connected screen's three signal bars are filled (W7 § 2). */
    val signalBars: Int
        get() = when (this) {
            EXCELLENT -> 3
            GOOD -> 2
            POOR -> 1
            LOST, UNKNOWN -> 0
        }
}

/** A remote participant as the transport sees it. [isAgent]: LiveKit's participant kind says so. */
data class TransportParticipant(
    val identity: String,
    val isSpeaking: Boolean = false,
    val isAudioEnabled: Boolean = true,
    val isAgent: Boolean = false,
    val isCameraEnabled: Boolean = false,
    /** Announced a hold with `spiral.hold`. */
    val isOnHold: Boolean = false,
    val connectionQuality: ConnectionQuality = ConnectionQuality.UNKNOWN,
    val attributes: Map<String, String> = emptyMap(),
)

enum class TrackKind { AUDIO, VIDEO }

enum class TrackSource { UNKNOWN, MICROPHONE, CAMERA, SCREEN_SHARE_AUDIO, SCREEN_SHARE_VIDEO }

/** A remote publication. */
data class TransportTrack(
    val identity: String,
    val name: String,
    val isSubscribed: Boolean = false,
    val kind: TrackKind = TrackKind.AUDIO,
    val trackId: String = "",
    val source: TrackSource = TrackSource.UNKNOWN,
    val isMuted: Boolean = false,
    val isStreamPaused: Boolean = false,
    /**
     * Its publisher declared it encrypted (LiveKit's `encryptionType`): what Rust's rule reads, never a verdict by itself. No default:
     * every source says it, so a track nobody vouched for is never taken as encrypted.
     */
    val isEncrypted: Boolean,
)

/**
 * Every fact the derived state depends on (W7 § 4.1, iOS `NativeCallDerivationInputs`): a new
 * source of truth becomes an input, so [derive] stays total. The session writes them; nothing else does.
 */
data class DerivationInputs(
    val memberships: List<CallMembership> = emptyList(),
    /** Their membership ended during this call while their media is still on the SFU (bug S2); see [departedIdentities]. */
    val departedIdentities: Set<String> = emptySet(),
    /** The person on a group's stage, whose camera deserves the top layer. */
    val stagedUserId: String? = null,
    val identitiesWithKeys: Set<String> = emptySet(),
    /** Frames stopped decrypting after a key arrived: presentation only, the track stays subscribed. */
    val identitiesWithEncryptionFailure: Set<String> = emptySet(),
    val transportParticipants: List<TransportParticipant> = emptyList(),
    val transportTracks: List<TransportTrack> = emptyList(),
    val isLocalSpeaking: Boolean = false,
    val localConnectionQuality: ConnectionQuality = ConnectionQuality.UNKNOWN,
    val isMicrophoneEnabled: Boolean = true,
    val isCameraEnabled: Boolean = false,
    val isLocalOnHold: Boolean = false,
    /** Held behind another Spiral call: nothing of this one may play. A phone call's hold leaves the plan alone. */
    val holdSilencesMedia: Boolean = false,
    /** The identity the transport assigned us; null until connected. */
    val transportLocalIdentity: String? = null,
    /** Our MatrixRTC identity, `<mxid>:<device>`. */
    val ownIdentity: String = "",
    val isRoomEncrypted: Boolean = false,
    /**
     * The publications Rust calls unencrypted media in this call (`spiral_call_media_is_unencrypted`, SDK spiral.7, the same rule as
     * iOS's): the session asks it per track and writes the answer here, and the derivation adds no rule of its own. They are refused,
     * audio and video alike, their publisher waits for keys, and they make no tile.
     */
    val unencryptedTracks: Set<TrackKey> = emptySet(),
    /**
     * The audio publications this device plays, by Rust's verdict (`spiral_call_audio_track`: the microphones, screen-share audio, and of
     * the translation lanes only those in the language the person hears). The session asks and writes the answer; nothing here adds to it.
     */
    val playedAudioTracks: Set<TrackKey> = emptySet(),
    /**
     * The user IDs of the call's agents, and whether one of them records, as Rust has them (`spiral_call_roster`, `spiral_call_agent_live`):
     * through a dropped link too, when LiveKit has nobody. The session asks and writes the answer; nothing here adds to it.
     */
    val agents: Set<String> = emptySet(),
    val isRecording: Boolean = false,
)

/** One row of the roster: a user, represented by one of their devices. */
data class CallParticipant(
    val id: String,
    val userId: String,
    val isAgent: Boolean,
    val mediaState: MediaState,
    val isSpeaking: Boolean,
    val isAudioEnabled: Boolean,
    val isLocal: Boolean,
    val isVideoEnabled: Boolean = false,
    val isOnHold: Boolean = false,
    val isReconnecting: Boolean = false,
) {
    enum class MediaState { CONNECTING, WAITING_FOR_KEYS, CONNECTED }
}

/** A video to render: the local preview, or one remote publication. */
data class VideoSource(val identity: String, val trackId: String, val isLocal: Boolean, val source: TrackSource = TrackSource.CAMERA)

/** A tile of a video call; [source] is null when there is no picture to show (camera off, or not seen yet). */
data class VideoTile(val participant: CallParticipant, val source: VideoSource?, val isStreamPaused: Boolean = false)

/** One publication, for the plan's exclusions and its equality. */
data class TrackKey(val identity: String, val trackId: String, val name: String)

/** What should be subscribed. Pure and comparable, so the worker skips a plan equal to the applied one. */
data class SubscriptionPlan(
    val authorizedIdentities: Set<String>,
    /** Every publication on the SFU, subscribed or not: a lane published after the plan settled makes a new plan. */
    val publications: Set<TrackKey>,
    /** [DerivationInputs.playedAudioTracks]. Audio that isn't here is never subscribed: a track published since waits for the next plan. */
    val playedAudioTracks: Set<TrackKey>,
    val visibleVideoIdentities: Set<String>,
    /** The staged person's devices in a group: the top layer for them, the lowest for the strip. */
    val stagedVideoIdentities: Set<String>,
    val userIdByIdentity: Map<String, String>,
    /** [DerivationInputs.unencryptedTracks]: never subscribed, whatever else the plan says. */
    val unencryptedTracks: Set<TrackKey> = emptySet(),
) {
    fun isTrackExcluded(identity: String, name: String, kind: TrackKind, trackId: String = ""): Boolean {
        val track = TrackKey(identity, trackId, name)
        // An encrypted call plays encrypted media only, by Rust's rule: audio and video alike
        if (track in unencryptedTracks) return true
        return if (kind == TrackKind.AUDIO) track !in playedAudioTracks else identity !in visibleVideoIdentities
    }
}

/** Everything the call shows and does, from [DerivationInputs] alone. */
data class DerivedState(
    val participants: List<CallParticipant>,
    val subscriptionPlan: SubscriptionPlan,
    /** On the SFU with a membership and, in an encrypted room, a key: whose media may play (also while held). */
    val authorizedIdentities: Set<String>,
    /** Somebody's camera or screen is live. */
    val hasActiveVideo: Boolean,
    val videoTiles: List<VideoTile>,
    /** REC in the header and on the bar (W7 § 4.11). */
    val isRecording: Boolean,
    val connectionQuality: ConnectionQuality,
)

/**
 * The call's derived state as one pure function of all its inputs (iOS `NativeCallStateDerivation.derive`), without the departed's media.
 */
fun derive(allInputs: DerivationInputs): DerivedState {
    val inputs = withoutDeparted(allInputs)
    val membershipsByIdentity = inputs.memberships.associateBy { it.identity }
    val authorized = inputs.transportParticipants.map { it.identity }
        .filter { isMediaAuthorized(it, membershipsByIdentity, inputs.identitiesWithKeys, inputs.isRoomEncrypted) }
        .toSet()
    val participants = roster(inputs, membershipsByIdentity)
    return DerivedState(
        participants = participants,
        subscriptionPlan = plan(inputs, authorized, membershipsByIdentity),
        authorizedIdentities = authorized,
        hasActiveVideo = participants.any { it.isVideoEnabled },
        videoTiles = videoTiles(inputs, participants),
        isRecording = inputs.isRecording,
        connectionQuality = inputs.localConnectionQuality,
    )
}

/**
 * Who has left the call by membership while their media is still on the SFU (bug S2): the previous departed and the
 * memberships that ended since, minus who is back, of those still on the transport.
 */
fun departedIdentities(previous: DerivationInputs, inputs: DerivationInputs): Set<String> {
    val current = inputs.memberships.map { it.identity }.toSet()
    val ended = previous.memberships.map { it.identity }.toSet() - current
    val onTransport = inputs.transportParticipants.map { it.identity }.toSet()
    return previous.departedIdentities + ended - current intersect onTransport
}

/** Authorised to play: on the SFU, with a membership, and in an encrypted room with its key. Nothing else is subscribed. */
fun isMediaAuthorized(
    identity: String,
    membershipsByIdentity: Map<String, CallMembership>,
    identitiesWithKeys: Set<String>,
    isRoomEncrypted: Boolean,
): Boolean = identity in membershipsByIdentity && (!isRoomEncrypted || identity in identitiesWithKeys)

private fun withoutDeparted(inputs: DerivationInputs): DerivationInputs {
    if (inputs.departedIdentities.isEmpty()) return inputs
    return inputs.copy(
        transportParticipants = inputs.transportParticipants.filter { it.identity !in inputs.departedIdentities },
        transportTracks = inputs.transportTracks.filter { it.identity !in inputs.departedIdentities },
    )
}

private fun DerivationInputs.userIdOf(identity: String, membershipsByIdentity: Map<String, CallMembership>) =
    membershipsByIdentity[identity]?.userId ?: userId(identity)

private fun plan(
    inputs: DerivationInputs,
    allAuthorized: Set<String>,
    membershipsByIdentity: Map<String, CallMembership>,
): SubscriptionPlan {
    // Held behind another Spiral call, nothing of this one may play: the two share the audio. Video too.
    val authorized = if (inputs.holdSilencesMedia) emptySet() else allAuthorized
    val userIdByIdentity = inputs.transportParticipants.associate { it.identity to inputs.userIdOf(it.identity, membershipsByIdentity) }
    val visibleVideo = inputs.transportTracks.filter { it.kind == TrackKind.VIDEO && it.identity in authorized }.map { it.identity }.toSet()
    return SubscriptionPlan(
        authorizedIdentities = authorized,
        publications = inputs.transportTracks.map { TrackKey(it.identity, it.trackId, it.name) }.toSet(),
        playedAudioTracks = inputs.playedAudioTracks,
        visibleVideoIdentities = visibleVideo,
        stagedVideoIdentities = inputs.stagedUserId?.let { staged -> visibleVideo.filter { userIdByIdentity[it] == staged }.toSet() }.orEmpty(),
        userIdByIdentity = userIdByIdentity,
        unencryptedTracks = inputs.unencryptedTracks,
    )
}

/** Local first, then one row per remote user sorted by user id (W7 § 4.4). */
private fun roster(inputs: DerivationInputs, membershipsByIdentity: Map<String, CallMembership>): List<CallParticipant> {
    val localIdentity = inputs.transportLocalIdentity ?: inputs.ownIdentity
    val localUserId = inputs.userIdOf(localIdentity, membershipsByIdentity)
    val local = CallParticipant(
        id = localIdentity,
        userId = localUserId,
        isAgent = false,
        mediaState = CallParticipant.MediaState.CONNECTED,
        isSpeaking = inputs.isLocalSpeaking,
        isAudioEnabled = inputs.isMicrophoneEnabled,
        isLocal = true,
        isVideoEnabled = inputs.isCameraEnabled,
        isOnHold = inputs.isLocalOnHold,
    )
    val remoteByIdentity = inputs.transportParticipants.associateBy { it.identity }
    // A device sending media Rust calls unencrypted waits for keys, as iOS shows it
    val unencrypted = inputs.unencryptedTracks.map { it.identity }.toSet()
    val activeVideo = inputs.transportTracks.filter { it.kind == TrackKind.VIDEO && !it.isMuted }.map { it.identity }.toSet()
    val membershipsByUser = inputs.memberships.filter { it.userId != localUserId }.groupBy { it.userId }.toMutableMap()
    // LiveKit can beat MatrixRTC to the client; only its own agent kind is safe to show before a membership.
    for (media in inputs.transportParticipants.filter { it.isAgent }) {
        val user = inputs.userIdOf(media.identity, membershipsByIdentity)
        if (user != localUserId && user !in membershipsByUser) membershipsByUser[user] = listOf(CallMembership(user, "", media.identity))
    }
    val remote = membershipsByUser.map { (user, memberships) ->
        val ordered = memberships.sortedBy { it.identity }
        val representative = ordered.firstOrNull { it.identity in activeVideo }
            ?: ordered.firstOrNull { remoteByIdentity[it.identity]?.isSpeaking == true }
            ?: ordered.firstOrNull { it.identity in remoteByIdentity }
            ?: ordered.first()
        val media = ordered.mapNotNull { remoteByIdentity[it.identity] }
        val isHealthy = ordered.any {
            it.identity in remoteByIdentity &&
                (
                    !inputs.isRoomEncrypted ||
                        it.identity in inputs.identitiesWithKeys &&
                        it.identity !in inputs.identitiesWithEncryptionFailure &&
                        it.identity !in unencrypted
                    )
        }
        val mediaState = when {
            media.isEmpty() -> CallParticipant.MediaState.CONNECTING
            !isHealthy -> CallParticipant.MediaState.WAITING_FOR_KEYS
            else -> CallParticipant.MediaState.CONNECTED
        }
        // Every device of theirs announced a hold: silence is not speech, a dark camera is not video.
        val isOnHold = media.isNotEmpty() && media.all { it.isOnHold }
        CallParticipant(
            id = representative.identity,
            userId = user,
            isAgent = user in inputs.agents,
            mediaState = mediaState,
            isSpeaking = !isOnHold && media.any { it.isSpeaking },
            isAudioEnabled = media.any { it.isAudioEnabled },
            isLocal = false,
            isVideoEnabled = !isOnHold && (media.any { it.isCameraEnabled } || ordered.any { it.identity in activeVideo }),
            isOnHold = isOnHold,
            isReconnecting = media.isNotEmpty() && media.all { it.connectionQuality == ConnectionQuality.LOST },
        )
    }.sortedBy { it.userId }
    return listOf(local) + remote
}

/** An agent is never a tile; the local one goes last, on top. A remote: screen share, else camera, else any video. */
private fun videoTiles(inputs: DerivationInputs, participants: List<CallParticipant>): List<VideoTile> {
    // Video Rust calls unencrypted makes no tile, as its audio doesn't play
    val videoByIdentity = inputs.transportTracks
        .filter { it.kind == TrackKind.VIDEO && it.isSubscribed && !it.isMuted && TrackKey(it.identity, it.trackId, it.name) !in inputs.unencryptedTracks }
        .groupBy { it.identity }
    return participants.filter { !it.isAgent }.sortedBy { it.isLocal }.map { participant ->
        when {
            !participant.isVideoEnabled -> VideoTile(participant, null)
            participant.isLocal -> VideoTile(participant, VideoSource(participant.id, "", isLocal = true))
            else -> {
                val tracks = videoByIdentity[participant.id].orEmpty()
                val track = tracks.firstOrNull { it.source == TrackSource.SCREEN_SHARE_VIDEO }
                    ?: tracks.firstOrNull { it.source == TrackSource.CAMERA }
                    ?: tracks.firstOrNull()
                // Camera said on, publication not seen yet: the placeholder, not an empty frame.
                track?.let { VideoTile(participant, VideoSource(it.identity, it.trackId, isLocal = false, source = it.source), it.isStreamPaused) }
                    ?: VideoTile(participant, null)
            }
        }
    }
}
