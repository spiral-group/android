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
)

/**
 * Every fact the derived state depends on (W7 § 4.1, iOS `NativeCallDerivationInputs` without translation): a new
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
    /** Agent user ids from the room's member hints. */
    val serviceMembers: Set<String> = emptySet(),
    val isRoomEncrypted: Boolean = false,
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
    val channel: ListeningChannel,
    /** Translation tracks their publisher's own document doesn't list: never subscribed. */
    val staleTranslationTracks: Set<TrackKey>,
    val visibleVideoIdentities: Set<String>,
    /** The staged person's devices in a group: the top layer for them, the lowest for the strip. */
    val stagedVideoIdentities: Set<String>,
    val userIdByIdentity: Map<String, String>,
    val ownUserId: String,
) {
    fun isTrackExcluded(identity: String, name: String, kind: TrackKind, trackId: String = "", source: TrackSource = TrackSource.UNKNOWN): Boolean {
        // Video has its own policy: the listening rules read an unnamed publication as a microphone.
        if (kind != TrackKind.AUDIO) return identity !in visibleVideoIdentities
        if (TrackKey(identity, trackId, name) in staleTranslationTracks) return true
        // Screen-share audio is presentation audio, not a raw microphone: translation never replaces it.
        if (source == TrackSource.SCREEN_SHARE_AUDIO && !isTranslationTrack(name)) return false
        return isTrackExcludedByListening(name, channel, ownUserId)
    }
}

/** Everything the call shows and does, from [DerivationInputs] alone. */
data class DerivedState(
    val participants: List<CallParticipant>,
    val subscriptionPlan: SubscriptionPlan,
    /** On the SFU with a membership and, in an encrypted room, a key: whose media may play (also while held). */
    val authorizedIdentities: Set<String>,
    /** For the state machine's presence rules. */
    val presence: Presence,
    /** Somebody's camera or screen is live. */
    val hasActiveVideo: Boolean,
    val videoTiles: List<VideoTile>,
    /** The agents' documents, verbatim, by identity. */
    val agentStateDocuments: Map<String, String>,
    /** Agents' claims by user id. */
    val agentClaims: Map<String, AgentClaim>,
    val connectionQuality: ConnectionQuality,
) {
    /** REC in the header, on the bar and in PiP (W7 § 4.11). */
    val isRecording: Boolean get() = agentClaims.values.any { it.isRecording }
}

/**
 * The call's derived state as one pure function of all its inputs (iOS `NativeCallStateDerivation.derive`). Presence
 * reads the departed's media too: a membership blip must not end a call whose peer still talks; every other pass doesn't.
 */
fun derive(allInputs: DerivationInputs): DerivedState {
    val inputs = withoutDeparted(allInputs)
    val membershipsByIdentity = inputs.memberships.associateBy { it.identity }
    val ownUserId = membershipsByIdentity[inputs.ownIdentity]?.userId ?: userId(inputs.ownIdentity)
    val agents = agentUserIds(inputs, membershipsByIdentity, ownUserId)
    val stale = staleTranslationTracks(inputs)
    val authorized = inputs.transportParticipants.map { it.identity }
        .filter { isMediaAuthorized(it, membershipsByIdentity, inputs.identitiesWithKeys, inputs.isRoomEncrypted) }
        .toSet()
    val participants = roster(inputs, membershipsByIdentity, agents)
    val presenceAgents = if (allInputs.departedIdentities.isEmpty()) agents else agentUserIds(allInputs, membershipsByIdentity, ownUserId)
    return DerivedState(
        participants = participants,
        subscriptionPlan = plan(inputs, authorized, stale, membershipsByIdentity, ownUserId),
        authorizedIdentities = authorized,
        presence = presence(allInputs, membershipsByIdentity, presenceAgents, authorized, ownUserId),
        hasActiveVideo = participants.any { it.isVideoEnabled },
        videoTiles = videoTiles(inputs, participants),
        agentStateDocuments = inputs.transportParticipants.mapNotNull { p -> agentDocument(p.attributes)?.let { p.identity to it } }.toMap(),
        agentClaims = inputs.transportParticipants.mapNotNull { p ->
            agentClaim(p.attributes)?.let { (membershipsByIdentity[p.identity]?.userId ?: userId(p.identity)) to it }
        }.toMap(),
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

/**
 * Who is an agent, in user ids (W7 § 4.2): the room's service members, members our agent rule names, and any SFU
 * participant that is LiveKit's agent kind, publishes a valid document or has an agent's name.
 */
private fun agentUserIds(inputs: DerivationInputs, membershipsByIdentity: Map<String, CallMembership>, ownUserId: String): Set<String> {
    val agents = inputs.serviceMembers.toMutableSet()
    inputs.memberships.filter { isAgent(it.userId, ownUserId) }.mapTo(agents) { it.userId }
    for (participant in inputs.transportParticipants) {
        val user = inputs.userIdOf(participant.identity, membershipsByIdentity)
        if (participant.isAgent || agentDocument(participant.attributes) != null || isAgent(user, ownUserId)) agents += user
    }
    return agents
}

/** Translation tracks their publisher's own document doesn't list: a stale lane, or a name anybody can publish. */
private fun staleTranslationTracks(inputs: DerivationInputs): Set<TrackKey> {
    val claims = inputs.transportParticipants.mapNotNull { p -> agentClaim(p.attributes)?.let { p.identity to it.translation } }.toMap()
    return inputs.transportTracks
        .filter { it.kind == TrackKind.AUDIO && isTranslationTrack(it.name) && !isListed(it.name, claims[it.identity]) }
        .map { TrackKey(it.identity, it.trackId, it.name) }
        .toSet()
}

private fun plan(
    inputs: DerivationInputs,
    allAuthorized: Set<String>,
    stale: Set<TrackKey>,
    membershipsByIdentity: Map<String, CallMembership>,
    ownUserId: String,
): SubscriptionPlan {
    // Held behind another Spiral call, nothing of this one may play: the two share the audio. Video too.
    val authorized = if (inputs.holdSilencesMedia) emptySet() else allAuthorized
    val userIdByIdentity = inputs.transportParticipants.associate { it.identity to inputs.userIdOf(it.identity, membershipsByIdentity) }
    val visibleVideo = inputs.transportTracks.filter { it.kind == TrackKind.VIDEO && it.identity in authorized }.map { it.identity }.toSet()
    return SubscriptionPlan(
        authorizedIdentities = authorized,
        publications = inputs.transportTracks.map { TrackKey(it.identity, it.trackId, it.name) }.toSet(),
        channel = ListeningChannel.Original,
        staleTranslationTracks = stale,
        visibleVideoIdentities = visibleVideo,
        stagedVideoIdentities = inputs.stagedUserId?.let { staged -> visibleVideo.filter { userIdByIdentity[it] == staged }.toSet() }.orEmpty(),
        userIdByIdentity = userIdByIdentity,
        ownUserId = ownUserId,
    )
}

/** Local first, then one row per remote user sorted by user id (W7 § 4.4). */
private fun roster(inputs: DerivationInputs, membershipsByIdentity: Map<String, CallMembership>, agents: Set<String>): List<CallParticipant> {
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
                (!inputs.isRoomEncrypted || it.identity in inputs.identitiesWithKeys && it.identity !in inputs.identitiesWithEncryptionFailure)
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
            isAgent = user in agents,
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

/** W7 § 4.6: who answers and who holds a call open. An agent twin counts only on the SFU, never by a membership alone. */
private fun presence(
    inputs: DerivationInputs,
    membershipsByIdentity: Map<String, CallMembership>,
    agents: Set<String>,
    authorized: Set<String>,
    ownUserId: String,
): Presence {
    val humanMemberships = inputs.memberships.filter { it.userId != ownUserId && it.userId !in agents }
    val humansOnTransport = inputs.transportParticipants.filter { p ->
        val user = inputs.userIdOf(p.identity, membershipsByIdentity)
        if (user == ownUserId || user in agents) return@filter false
        val membership = membershipsByIdentity[p.identity]
        // Not in MatrixRTC yet: LiveKit's kind keeps an agent from answering, and a connection whose owner left the
        // session must not hold the call open, so only live media counts.
        membership?.let { it.userId !in agents } ?: (!p.isAgent && (p.isAudioEnabled || p.isCameraEnabled || p.isSpeaking))
    }.map { it.identity }
    val agentsOnTransport = inputs.transportParticipants.filter { p ->
        val user = inputs.userIdOf(p.identity, membershipsByIdentity)
        user != ownUserId && (p.isAgent || user in agents)
    }.map { it.identity }
    val humanOnTransport = inputs.transportParticipants.any { p ->
        val user = inputs.userIdOf(p.identity, membershipsByIdentity)
        user != ownUserId && user !in agents && !p.isAgent
    }
    return Presence(
        human = humanMemberships.isNotEmpty() || humansOnTransport.isNotEmpty(),
        authorizedHuman = humansOnTransport.any { it in authorized },
        agent = agentsOnTransport.isNotEmpty(),
        authorizedAgent = agentsOnTransport.any { it in authorized },
        sfuHuman = humanOnTransport,
    )
}

/** An agent is never a tile; the local one goes last, on top. A remote: screen share, else camera, else any video. */
private fun videoTiles(inputs: DerivationInputs, participants: List<CallParticipant>): List<VideoTile> {
    val videoByIdentity = inputs.transportTracks.filter { it.kind == TrackKind.VIDEO && it.isSubscribed && !it.isMuted }.groupBy { it.identity }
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
