/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/**
 * W7 § 14's `derive`, `departed`, `trackExcluded` and `signalBars`, row by row. What `derive`'s rows say of who answers and who holds the call
 * is Rust's now (`spiral_call_party`), run on a device by `libraries/matrix/impl` (call-presentation.json, `party`).
 */
class CallDerivationTest {
    private val w7 = vectors("call-vectors.json")

    @Test
    fun `derive gives every row's state`() {
        val rows = w7.getValue("derive").rows
        assertWithMessage("rows").that(rows).hasSize(15)
        val failures = rows.mapNotNull { row ->
            val name = row["name"].text!!
            val derived = derive(inputsOf(row))
            val out = row.getValue("out").jsonObject
            val wrong = buildList {
                fun check(key: String, got: Any?, want: Any?) {
                    if (got != want) add("$key $got, want $want")
                }
                out["authorized"]?.let { check("authorized", derived.authorizedIdentities, it.texts.toSet()) }
                out["planAuthorized"]?.let { check("planAuthorized", derived.subscriptionPlan.authorizedIdentities, it.texts.toSet()) }
                out["roster"]?.let { want ->
                    val got = derived.participants.map { listOf(it.userId, camel(it.mediaState.name)) }
                    check("roster", got, want.pairs.map { pair -> pair.map { it.text } })
                }
                out["tiles"]?.let { check("tiles", derived.videoTiles.map { tile -> tile.participant.userId }, it.texts) }
                for ((key, pick) in rosterFlags) {
                    out[key]?.jsonObject?.forEach { (user, want) ->
                        check("$key of $user", derived.participants.firstOrNull { it.userId == user }?.let(pick), want.flag)
                    }
                }
            }
            wrong.takeIf { it.isNotEmpty() }?.let { "$name: ${it.joinToString("; ")}" }
        }
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }

    @Test
    fun `departed identities are those whose membership ended, still on the SFU`() {
        val rows = w7.getValue("departed").rows
        assertWithMessage("rows").that(rows).hasSize(4)
        for ((i, row) in rows.withIndex()) {
            val previous = DerivationInputs(memberships = row["prevMembers"].texts.map(::membership), departedIdentities = row["prevDeparted"].texts.toSet())
            val inputs = DerivationInputs(
                memberships = row["members"].texts.map(::membership),
                transportParticipants = row["transport"].texts.map { TransportParticipant(it) },
            )
            assertWithMessage("departed row $i $row").that(departedIdentities(previous, inputs)).isEqualTo(row["out"].texts.toSet())
        }
    }

    @Test
    fun `a video plays from whoever may be heard, and audio only as Rust says`() {
        val rows = w7.getValue("trackExcluded").rows
        assertWithMessage("rows").that(rows).hasSize(9)
        for ((i, row) in rows.withIndex()) {
            val publisher = "@pub:s.org:P"
            val name = row["name"].text!!
            val kind = TrackKind.valueOf(constant(row["kind"].text!!))
            val track = TransportTrack(publisher, name, kind = kind, trackId = "T", isEncrypted = true)
            val inputs = DerivationInputs(
                ownIdentity = ME,
                memberships = if (row["authorized"].flag == true) listOf(membership(publisher)) else emptyList(),
                transportParticipants = listOf(TransportParticipant(publisher)),
                transportTracks = listOf(track),
            )
            val excluded = derive(inputs).subscriptionPlan.isTrackExcluded(publisher, name, kind, "T")
            if (kind == TrackKind.VIDEO) {
                assertWithMessage("trackExcluded row $i $row").that(excluded).isEqualTo(row["out"].flag)
            } else {
                // The audio rows' own answers are Rust's now (`spiral_call_audio_track`, the SDK's call-tracks vectors, run on a device in
                // libraries/matrix/impl): here a track it doesn't name stays out whatever it is called, and one it names plays
                assertWithMessage("audio row $i unnamed").that(excluded).isTrue()
                val played = derive(inputs.copy(playedAudioTracks = setOf(TrackKey(publisher, "T", name)))).subscriptionPlan
                assertWithMessage("audio row $i played").that(played.isTrackExcluded(publisher, name, kind, "T")).isFalse()
            }
        }
    }

    @Test
    fun `another language to hear is another plan, with the same publications`() {
        val lane = TransportTrack("@a:s.org:A", "lt:uk:@bob:s.org", trackId = "T", isEncrypted = true)
        val inputs = DerivationInputs(ownIdentity = ME, transportTracks = listOf(lane))
        val original = derive(inputs).subscriptionPlan
        val listening = derive(inputs.copy(playedAudioTracks = setOf(TrackKey(lane.identity, lane.trackId, lane.name)))).subscriptionPlan
        assertThat(listening).isNotEqualTo(original)
        assertThat(listening.publications).isEqualTo(original.publications)
    }

    @Test
    fun `media Rust calls unencrypted is refused, its publisher waits for keys and it makes no tile`() {
        val peer = "@bob:s.org:B"
        val video = TransportTrack(peer, "cam", isSubscribed = true, kind = TrackKind.VIDEO, trackId = "TV", source = TrackSource.CAMERA, isEncrypted = false)
        val audio =
            TransportTrack(peer, "mic", isSubscribed = true, kind = TrackKind.AUDIO, trackId = "TA", source = TrackSource.MICROPHONE, isEncrypted = true)
        val inputs = DerivationInputs(
            ownIdentity = ME,
            isRoomEncrypted = true,
            memberships = listOf(membership(ME), membership(peer)),
            identitiesWithKeys = setOf(peer),
            transportParticipants = listOf(TransportParticipant(peer, isCameraEnabled = true)),
            transportTracks = listOf(video, audio),
            playedAudioTracks = setOf(TrackKey(peer, "TA", "mic")),
        )
        // Rust's verdict as the session writes it: the video only
        val refused = derive(inputs.copy(unencryptedTracks = setOf(TrackKey(peer, "TV", "cam"))))
        assertThat(refused.subscriptionPlan.isTrackExcluded(peer, "cam", TrackKind.VIDEO, "TV")).isTrue()
        assertThat(refused.subscriptionPlan.isTrackExcluded(peer, "mic", TrackKind.AUDIO, "TA")).isFalse()
        assertThat(refused.participants.single { !it.isLocal }.mediaState).isEqualTo(CallParticipant.MediaState.WAITING_FOR_KEYS)
        assertThat(refused.videoTiles.single { !it.participant.isLocal }.source).isNull()
        // Without Rust's verdict the same declaration is no reason of the app's own
        val allowed = derive(inputs)
        assertThat(allowed.subscriptionPlan.isTrackExcluded(peer, "cam", TrackKind.VIDEO, "TV")).isFalse()
        assertThat(allowed.participants.single { !it.isLocal }.mediaState).isEqualTo(CallParticipant.MediaState.CONNECTED)
        assertThat(allowed.videoTiles.single { !it.participant.isLocal }.source?.trackId).isEqualTo("TV")
    }

    @Test
    fun `signal bars follow the link quality`() {
        val bars = w7.getValue("signalBars").jsonObject
        assertWithMessage("rows").that(bars.keys).hasSize(ConnectionQuality.entries.size)
        for ((quality, want) in bars) {
            assertWithMessage(quality).that(ConnectionQuality.valueOf(constant(quality)).signalBars.toLong()).isEqualTo(want.whole)
        }
    }

    @Test
    fun `the agents and REC are Rust's to say, with nobody on the media server too`() {
        val agent = "@assistant-b:spiral.md"
        val inputs = DerivationInputs(ownIdentity = ME, memberships = listOf(CallMembership(agent, "A", "$agent:A")))
        val dropped = derive(inputs.copy(agents = setOf(agent), isRecording = true))
        assertThat(dropped.participants.single { !it.isLocal }.isAgent).isTrue()
        assertThat(dropped.isRecording).isTrue()
        assertThat(derive(inputs).isRecording).isFalse()
    }

    private val rosterFlags: Map<String, (CallParticipant) -> Boolean> = mapOf(
        "hold" to { it.isOnHold },
        "speaking" to { it.isSpeaking },
        "video" to { it.isVideoEnabled },
        "reconnecting" to { it.isReconnecting },
    )

    private fun membership(identity: String) = CallMembership(userId(identity), identity.removePrefix(userId(identity)).removePrefix(":"), identity)

    private fun inputsOf(row: JsonObject) = DerivationInputs(
        ownIdentity = ME,
        isRoomEncrypted = row["encrypted"].flag ?: false,
        memberships = row["memberships"].texts.map(::membership),
        identitiesWithKeys = row["keys"].texts.toSet(),
        identitiesWithEncryptionFailure = row["failed"].texts.toSet(),
        departedIdentities = row["departed"].texts.toSet(),
        holdSilencesMedia = row["holdSilences"].flag ?: false,
        transportParticipants = row["transport"]?.rows.orEmpty().map { p ->
            TransportParticipant(
                identity = p["id"].text!!,
                isSpeaking = p["speaking"].flag ?: false,
                isAudioEnabled = p["audio"].flag ?: true,
                isAgent = p["agent"].flag ?: false,
                isCameraEnabled = p["camera"].flag ?: false,
                isOnHold = p["hold"].flag ?: false,
                connectionQuality = p["quality"].text?.let { ConnectionQuality.valueOf(constant(it)) } ?: ConnectionQuality.UNKNOWN,
            )
        },
    ).let { it.copy(agents = rustAgents(it)) }

    /** Rust's roster of [inputs] (`spiral_call_roster`, by the SDK's own vectors): the departed aren't in it. */
    private fun rustAgents(inputs: DerivationInputs): Set<String> {
        val users = inputs.memberships.associate { it.identity to it.userId }
        val present = inputs.transportParticipants.filter { it.identity !in inputs.departedIdentities }
        return (inputs.memberships.map { it.userId } + present.map { users[it.identity] ?: userId(it.identity) }).filter { isAgent(it, userId(ME)) }.toSet() +
            present.filter { it.isAgent }.map { users[it.identity] ?: userId(it.identity) }
    }
}
