/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import io.livekit.android.room.Room
import io.livekit.android.room.participant.ConnectionQuality
import io.livekit.android.room.participant.LocalParticipant
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.participant.RemoteParticipant
import io.livekit.android.room.track.LocalTrackPublication
import io.livekit.android.room.track.RemoteTrackPublication
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoQuality
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import livekit.LivekitModels

/** LiveKit's objects can't be made off a device (their constructors want an engine): mocks that keep the state we read. */
internal val anyRoom: Room = mockk(relaxed = true)

/**
 * A remote publication that behaves as LiveKit's for the walk: `subscribed` only once desired, allowed and its track
 * [hasTrack] (the track arrives after a subscribe).
 */
internal class TestPublication(
    val sid: String,
    val name: String = "microphone",
    val kind: Track.Kind = Track.Kind.AUDIO,
    val source: Track.Source = Track.Source.MICROPHONE,
) {
    var isDesired = false
    var hasTrack = true
    var isAllowed = true
    var isMuted = false

    /** What its publisher declared: encrypted, as in every call of ours. */
    var encryption: LivekitModels.Encryption.Type = LivekitModels.Encryption.Type.GCM

    /** The subscribed track, when a test needs one: its stream state is what the SFU says. */
    var track: Track? = null
    val subscribeCalls = mutableListOf<Boolean>()
    val qualities = mutableListOf<VideoQuality>()

    val mock: RemoteTrackPublication = mockk(relaxed = true) {
        every { sid } answers { this@TestPublication.sid }
        every { name } answers { this@TestPublication.name }
        every { kind } answers { this@TestPublication.kind }
        every { source } answers { this@TestPublication.source }
        every { muted } answers { isMuted }
        every { encryptionType } answers { encryption }
        every { track } answers { this@TestPublication.track }
        every { isDesired } answers { this@TestPublication.isDesired }
        every { subscriptionAllowed } answers { isAllowed }
        every { subscribed } answers { this@TestPublication.isDesired && isAllowed && hasTrack }
        every { setSubscribed(any()) } answers {
            this@TestPublication.isDesired = firstArg()
            subscribeCalls += firstArg<Boolean>()
        }
        every { setVideoQuality(any()) } answers { qualities += firstArg<VideoQuality>() }
    }
}

internal fun remoteParticipant(
    identity: String,
    vararg publications: TestPublication,
    kind: Participant.Kind = Participant.Kind.STANDARD,
): RemoteParticipant = mockk(relaxed = true) {
    every { this@mockk.identity } returns Participant.Identity(identity)
    every { this@mockk.kind } returns kind
    every { trackPublications } returns publications.associate { it.sid to it.mock }
    every { isSpeaking } returns false
    every { isMicrophoneEnabled } returns true
    every { isCameraEnabled } returns false
    every { connectionQuality } returns ConnectionQuality.UNKNOWN
    every { attributes } returns emptyMap()
}

/**
 * Our participant, with a microphone publication that exists while [microphone] isn't null. Muting goes through the
 * publication, as LiveKit's does, and returns false without one.
 */
internal class TestLocalParticipant(identity: String) {
    var identity: String? = identity
    var microphone: LocalTrackPublication? = null
    var camera: LocalTrackPublication? = null

    val mock: LocalParticipant = mockk(relaxed = true) {
        every { this@mockk.identity } answers { this@TestLocalParticipant.identity?.let(Participant::Identity) }
        every { getTrackPublication(Track.Source.MICROPHONE) } answers { microphone }
        every { getTrackPublication(Track.Source.CAMERA) } answers { camera }
        every { trackPublications } answers { listOfNotNull(microphone, camera).associateBy { it.sid } }
        coEvery { setMicrophoneEnabled(any()) } answers {
            microphone?.muted = !firstArg<Boolean>()
            microphone != null
        }
        every { isSpeaking } returns false
        every { connectionQuality } returns ConnectionQuality.UNKNOWN
        every { isMicrophoneEnabled } answers { microphone?.muted == false }
        every { isCameraEnabled } returns false
    }
}

/** A local publication whose `muted` is remembered. */
internal fun localPublication(
    sid: String = "TR_LOCAL_MIC",
    source: Track.Source = Track.Source.MICROPHONE,
    track: Track? = null,
    isMuted: Boolean = false,
): LocalTrackPublication {
    var muted = isMuted
    return mockk(relaxed = true) {
        every { this@mockk.sid } returns sid
        every { this@mockk.source } returns source
        every { kind } returns if (source == Track.Source.CAMERA) Track.Kind.VIDEO else Track.Kind.AUDIO
        every { this@mockk.track } returns track
        every { this@mockk.muted } answers { muted }
        every { this@mockk.muted = any() } answers { muted = firstArg() }
    }
}
