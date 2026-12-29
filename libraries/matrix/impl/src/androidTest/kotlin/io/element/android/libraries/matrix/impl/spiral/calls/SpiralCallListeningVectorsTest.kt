/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.MatrixRtcMembership
import org.matrix.rustcomponents.sdk.SpiralCallAudioPublication
import org.matrix.rustcomponents.sdk.SpiralCallLaneSeen
import org.matrix.rustcomponents.sdk.SpiralCallLink
import org.matrix.rustcomponents.sdk.SpiralCallListening
import org.matrix.rustcomponents.sdk.SpiralCallListeningInputs
import org.matrix.rustcomponents.sdk.SpiralCallListeningMemory
import org.matrix.rustcomponents.sdk.SpiralCallParticipant
import org.matrix.rustcomponents.sdk.SpiralCallRosterInputs
import org.matrix.rustcomponents.sdk.SpiralCallTrackGain
import org.matrix.rustcomponents.sdk.SpiralCallUnairedCoverage
import org.matrix.rustcomponents.sdk.spiralCallListening
import org.matrix.rustcomponents.sdk.spiralCallRoster
import kotlin.math.round

/** call-listening.json (R5): who is heard in translation and how quietly their own voice plays, through the SDK's bindings on a device. */
@RunWith(AndroidJUnit4::class)
class SpiralCallListeningVectorsTest {
    @Test
    fun rustGivesEveryCaseTheAgreedAnswer() = runCallVectors(
        "call-listening.json",
        "c428c62879e4ff8f94dc0ca421c6c1026630303828ad8344d0971ba87b5fb2e1",
        CallVectorArea("coverage", 12, ::runLook),
        CallVectorArea("laneMemory", 11, ::runLook),
        CallVectorArea("unaired", 17, ::runSteps),
        CallVectorArea("ducking", 6, ::runLook),
        CallVectorArea("gain", 19, ::runLook),
        CallVectorArea("memory", 5, ::runLook),
    )

    private fun runLook(case: JsonObject): String? {
        val inputs = listeningInputs(case.getValue("call").jsonObject)
        val now = case.time("now")
        val answer = spiralCallListening(inputs, rosterOf(inputs), memory(case["memory"].orNull()?.jsonObject), now)
        // The memory it returns, given back with the same inputs and time, answers the same: a record survives the way through Kotlin
        return differs("listening", answer.json(), case["out"])
            ?: "given back".takeIf { spiralCallListening(inputs, rosterOf(inputs), answer.memory, now) != answer }
    }

    private fun runSteps(case: JsonObject): String? {
        var memory = memory(null)
        for (step in case.items("steps").map { it.jsonObject }) {
            val airs = step.flag("lane_airs")
            val given = listeningInputs(case.getValue("call").jsonObject)
            val inputs = given.copy(
                participants = given.participants.map { it.copy(isSpeaking = if (it.isLivekitAgent) airs else step.flag("bob_speaks")) },
                tracks = given.tracks.mapIndexed { i, track -> if (i == 0) track.copy(isMuted = !airs) else track },
            )
            val answer = spiralCallListening(inputs, rosterOf(inputs), memory, step.time("now"))
            step["out"].orNull()?.let { out -> differs("at ${step["now"]}", answer.json(), out)?.let { return it } }
            memory = answer.memory
        }
        return null
    }

    /** The call's roster with the link up: its live facts. */
    private fun rosterOf(inputs: SpiralCallListeningInputs) = spiralCallRoster(
        freshRosterMemory(),
        SpiralCallRosterInputs(inputs.ownUserId, SpiralCallLink.UP, inputs.memberships, inputs.participants),
        nowMs = 0u,
    ).roster

    private fun memory(value: JsonObject?) = SpiralCallListeningMemory(
        nowMs = value?.time("now_ms") ?: 0u,
        lanesSeen = value?.items("lanes_seen").orEmpty().map(::laneSeen),
        coverage = value?.items("coverage").orEmpty().map { it.jsonObject }.map {
            SpiralCallUnairedCoverage(
                speaker = it.text("speaker"),
                language = it.text("language"),
                spokenMs = it.time("spoken_ms"),
                speakingSinceMs = it.timeOrNull("speaking_since_ms"),
                lastSpokeAtMs = it.timeOrNull("last_spoke_at_ms"),
                airedMs = it.time("aired_ms"),
                airingSinceMs = it.timeOrNull("airing_since_ms"),
                isReleased = it.flag("is_released"),
            )
        },
    )

    private fun laneSeen(value: JsonElement): SpiralCallLaneSeen {
        val (agent, language, speaker) = value.jsonArray.map { checkNotNull(it.string()) }
        return SpiralCallLaneSeen(agent, language, speaker)
    }

    private fun SpiralCallListening.json() = mapOf(
        "channel" to channel,
        "produced" to producedLanguages,
        "covered" to covered,
        "faltered_speakers" to falteredSpeakers,
        "faltered_agents" to falteredAgents,
        "unaired" to unairedSpeakers,
        "unaired_speakers" to unairedSpeakers,
        "ducked_speakers" to duckedSpeakers,
        "ducked_identities" to duckedIdentities,
        "next_look_at_ms" to nextLookAtMs,
        "gains" to trackGains.map { listOf(it.sid, it.rounded) },
        "remembers" to (SpiralCallLaneSeen("@assistant-b:h:A", "en", "@bob:h") in memory.lanesSeen),
        "memory" to mapOf(
            "now_ms" to memory.nowMs,
            "lanes_seen" to memory.lanesSeen.map { listOf(it.agentIdentity, it.language, it.speaker) },
            "coverage" to memory.coverage.map {
                mapOf(
                    "speaker" to it.speaker,
                    "language" to it.language,
                    "spoken_ms" to it.spokenMs,
                    "speaking_since_ms" to it.speakingSinceMs,
                    "last_spoke_at_ms" to it.lastSpokeAtMs,
                    "aired_ms" to it.airedMs,
                    "airing_since_ms" to it.airingSinceMs,
                    "is_released" to it.isReleased,
                )
            },
        ),
    )
}

/** A call's live facts as call-listening.json writes them, and call-roster.json's steps after it. */
internal fun listeningInputs(call: JsonObject) = SpiralCallListeningInputs(
    ownUserId = call.text("me"),
    choice = call.textOrNull("choice"),
    isCallEncrypted = call.flag("encrypted"),
    memberships = call.items("memberships").map { it.jsonArray }.map { (user, identity, language) ->
        MatrixRtcMembership(checkNotNull(user.string()), "", checkNotNull(identity.string()), language.string())
    },
    participants = call.items("participants").map { it.jsonObject }.map {
        SpiralCallParticipant(it.text("identity"), it.flag("agent"), documentText(it["state"]), it.flag("speaking"))
    },
    tracks = call.items("tracks").map { it.jsonObject }.mapIndexed { i, track ->
        SpiralCallAudioPublication(
            identity = track.text("identity"),
            sid = "TR_$i",
            name = track.text("name"),
            isScreenShareAudio = track.flag("screen_share_audio"),
            isSubscribed = track.flag("subscribed", default = true),
            isMuted = track.flag("muted"),
            isEncrypted = track.flag("encrypted", default = true),
        )
    },
)

/** As the vectors write a gain: 0.15 is no float. */
internal val SpiralCallTrackGain.rounded: Double get() = round(gain * 100.0) / 100.0
