/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Whose voice may move a drawing, row by row of what a call can be in. */
class CallVoiceLevelsTest {
    @Test
    fun `everybody who may be heard, each with all of their devices, and oneself`() {
        assertThat(voices()).containsExactly(BOB, setOf(BOB_PHONE, BOB_TABLET), AGENT, setOf(AGENT_DEVICE), "@alice:s.org", setOf(ME))
    }

    @Test
    fun `nobody in a call held here, for whatever it is held`() {
        assertThat(voices(CALL.copy(isLocalOnHold = true))).isEmpty()
        assertThat(voices(CALL.copy(isLocalOnHold = true, holdSilencesMedia = true))).isEmpty()
    }

    @Test
    fun `not who may not be heard, one device of theirs or all`() {
        assertThat(voices(authorized = setOf(BOB_TABLET))).containsExactly(BOB, setOf(BOB_TABLET), "@alice:s.org", setOf(ME))
        assertThat(voices(authorized = emptySet())).containsExactly("@alice:s.org", setOf(ME))
    }

    @Test
    fun `not a device that announced a hold`() {
        val held = CALL.copy(transportParticipants = CALL.transportParticipants.map { it.copy(isOnHold = it.identity == BOB_PHONE) })
        assertThat(voices(held)[BOB]).containsExactly(BOB_TABLET)
    }

    @Test
    fun `not a device whose sound Rust calls unencrypted, but one whose picture is only`() {
        val sound = track(BOB_PHONE, "TR_1", TrackKind.AUDIO)
        val picture = track(BOB_TABLET, "TR_2", TrackKind.VIDEO)
        val refused = setOf(sound, picture).map { TrackKey(it.identity, it.trackId, it.name) }.toSet()

        assertThat(voices(CALL.copy(transportTracks = listOf(sound, picture), unencryptedTracks = refused))[BOB]).containsExactly(BOB_TABLET)
    }

    @Test
    fun `not a device whose key doesn't fit, which nobody hears`() {
        assertThat(voices(CALL.copy(identitiesWithEncryptionFailure = setOf(BOB_PHONE)))[BOB]).containsExactly(BOB_TABLET)
    }

    @Test
    fun `oneself only while the microphone is on, as the person has it and as the engine does`() {
        assertThat(voices(isMicrophoneWanted = false)).doesNotContainKey("@alice:s.org")
        assertThat(voices(CALL.copy(isMicrophoneEnabled = false))).doesNotContainKey("@alice:s.org")
    }

    @Test
    fun `sound of a translation that isn't played here, or is quiet, takes no voice away`() {
        val lane = track(AGENT_DEVICE, "TR_3", TrackKind.AUDIO)
        assertThat(voices(CALL.copy(transportTracks = listOf(lane), playedAudioTracks = emptySet()))).containsKey(AGENT)
    }

    private fun voices(inputs: DerivationInputs = CALL, authorized: Set<String> = EVERYBODY, isMicrophoneWanted: Boolean = true) =
        audibleVoices(inputs, authorized, isMicrophoneWanted)

    private fun track(identity: String, sid: String, kind: TrackKind) =
        TransportTrack(identity = identity, name = "", kind = kind, trackId = sid, isEncrypted = false)

    private companion object {
        const val BOB = "@bob:s.org"
        const val BOB_PHONE = "@bob:s.org:PHONE"
        const val BOB_TABLET = "@bob:s.org:TABLET"
        const val AGENT = "@assistant-x:s.org"
        const val AGENT_DEVICE = "@assistant-x:s.org:AGENT"
        val EVERYBODY = setOf(BOB_PHONE, BOB_TABLET, AGENT_DEVICE)
        val CALL = DerivationInputs(
            memberships = listOf(
                CallMembership(BOB, "PHONE", BOB_PHONE),
                CallMembership(BOB, "TABLET", BOB_TABLET),
                CallMembership(AGENT, "AGENT", AGENT_DEVICE),
                CallMembership("@alice:s.org", "A", ME),
            ),
            transportParticipants = listOf(TransportParticipant(BOB_PHONE), TransportParticipant(BOB_TABLET), TransportParticipant(AGENT_DEVICE)),
            transportLocalIdentity = ME,
            ownIdentity = ME,
        )
    }
}
