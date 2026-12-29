/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.MatrixRtcMembership
import org.matrix.rustcomponents.sdk.SpiralAgentCallGate
import org.matrix.rustcomponents.sdk.SpiralAgentLifecycle
import org.matrix.rustcomponents.sdk.SpiralAgentState
import org.matrix.rustcomponents.sdk.SpiralCallAudioVerdict
import org.matrix.rustcomponents.sdk.SpiralCallParticipant
import org.matrix.rustcomponents.sdk.SpiralTranslationSource
import org.matrix.rustcomponents.sdk.spiralAgentStateAttribute
import org.matrix.rustcomponents.sdk.spiralAgentStateParse
import org.matrix.rustcomponents.sdk.spiralCallAgents
import org.matrix.rustcomponents.sdk.spiralCallAudioTrack
import org.matrix.rustcomponents.sdk.spiralCallListeningChannel
import org.matrix.rustcomponents.sdk.spiralCallMediaIsUnencrypted
import org.matrix.rustcomponents.sdk.spiralCallTrackName
import org.matrix.rustcomponents.sdk.spiralCallUserOfIdentity
import org.matrix.rustcomponents.sdk.spiralIsLocalAgent

/**
 * call-tracks.json (R4), call-agents.json (R1) and agent-state.json (R3): the readers the call's translation stands on, through the SDK's
 * bindings on a device.
 */
@RunWith(AndroidJUnit4::class)
class SpiralCallReadersVectorsTest {
    @Test
    fun rustSaysOfEachTrackWhatItIsAndWhetherItPlays() = runCallVectors(
        "call-tracks.json",
        "2efe452a1c89ebb19c2906bdeb150abad67c567f1ea704a112e6392b2bcde013",
        CallVectorArea("name", 14) { case ->
            val name = spiralCallTrackName(case.text("track"))
            val got = mapOf(
                "is_translation" to name.isTranslation,
                "is_reserved" to name.isReserved,
                "language" to name.language,
                "speaker" to name.speaker,
            )
            differs("name", got, json(got.mapValues { (key, _) -> case[key] }))
        },
        CallVectorArea("audio", 39) { case ->
            val verdict = spiralCallAudioTrack(
                name = case.text("track"),
                isScreenShareAudio = case.flag("screen_share_audio"),
                publisher = case["publisher"].orNull()?.let(::publisher),
                channel = case.textOrNull("channel"),
                ownUserId = case.text("me"),
                isCallEncrypted = case.flag("call_encrypted"),
                isTrackEncrypted = case.flag("track_encrypted", default = true),
            )
            val got = when (verdict) {
                SpiralCallAudioVerdict.UNENCRYPTED -> "unencrypted"
                SpiralCallAudioVerdict.PLAY -> "play"
                SpiralCallAudioVerdict.STALE -> "stale"
                SpiralCallAudioVerdict.EXCLUDED -> "excluded"
            }
            differs("verdict", got, case["out"])
        },
        CallVectorArea("channel", 8) { case ->
            differs("channel", spiralCallListeningChannel(case.textOrNull("choice"), case.items("translations").map(::publisher)), case["out"])
        },
        CallVectorArea("media", 4) { case ->
            differs("refused", spiralCallMediaIsUnencrypted(case.flag("call_encrypted"), case.flag("track_encrypted")), case["out"])
        },
    )

    @Test
    fun rustSaysWhoIsAnAgent() = runCallVectors(
        "call-agents.json",
        "73b0a6950884b8ef04dd3be885c6dfaa8448d534650d6199ffcc11e6f3a6c2a3",
        CallVectorArea("isLocalAgent", 19) { differs("ok", spiralIsLocalAgent(it.text("user"), it.text("me")), it["ok"]) },
        CallVectorArea("userOfIdentity", 18) { differs("user", spiralCallUserOfIdentity(it.text("identity")), it["user"]) },
        CallVectorArea("callAgents", 13) { case ->
            val agents = spiralCallAgents(
                case.items("memberships").map { it.jsonObject }.map {
                    MatrixRtcMembership(it.text("user_id"), "", it.text("identity"), it.textOrNull("language"))
                },
                case.items("participants").map { it.jsonObject }.map {
                    SpiralCallParticipant(it.text("identity"), it.flag("is_livekit_agent"), it.textOrNull("agent_state"), isSpeaking = false)
                },
                case.text("me"),
            )
            differs("agents", agents, case["agents"])
        },
    )

    @Test
    fun rustReadsTheAgentsDocument() {
        // Compared like the SDK's own runner: a document or none, then the fields the case names
        val run = { case: JsonObject ->
            val got = json(spiralAgentStateParse(case.text("raw"))?.let(::fields))
            differs("document", got, case["expect"])
        }
        runCallVectors(
            "agent-state.json",
            "9f8e012cbdb3128d40e23d362ec88b13184872b4e574b98d301e690ac7d02c12",
            CallVectorArea("valid", 15, run),
            CallVectorArea("fields", 12, run),
            CallVectorArea("translation", 13, run),
            CallVectorArea("derived", 7, run),
            CallVectorArea("reasons", 13, run),
            CallVectorArea("forward", 5, run),
            CallVectorArea("backend", 3, run),
        )
    }

    /** `AGENT_STATE_ATTRIBUTE` of features/spiralcall/core, the name the session reads the document under. */
    @Test
    fun theDocumentsAttributeIsTheOneTheCallReads() {
        assertThat(spiralAgentStateAttribute()).isEqualTo("spiral.agent.state")
    }

    /** The live participant whose document says the translation the case gives. */
    private fun publisher(value: JsonElement): SpiralCallParticipant {
        val given = value.jsonObject
        val document = buildJsonObject {
            put("v", 6)
            put("agent", true)
            put("lifecycle", "live")
            put("leaving_reason", JsonNull)
            put("mode_epoch", 0)
            put("call", "live")
            putJsonArray("functions") {
                addJsonObject {
                    put("kind", "translation")
                    put("active", given.flag("active"))
                    put("style", "simultaneous")
                    put("source", "override")
                    put("for_language", given["for_language"] ?: JsonNull)
                    put("pocket", JsonNull)
                    put("owner", JsonNull)
                    putJsonArray("lanes") {
                        for ((speaker, language) in given.items("lanes").map { it.jsonArray }) {
                            addJsonObject {
                                put("speaker", speaker)
                                put("input", "voice")
                                put("language", language)
                            }
                        }
                    }
                    put("stopped", JsonNull)
                }
            }
        }
        return SpiralCallParticipant("@assistant-x:h:A", isLivekitAgent = true, agentState = document.toString(), isSpeaking = false)
    }

    private fun fields(state: SpiralAgentState) = mapOf(
        "lifecycle" to when (state.lifecycle) {
            SpiralAgentLifecycle.LIVE -> "live"
            SpiralAgentLifecycle.LEAVING -> "leaving"
        },
        "leaving_reason" to state.leavingReason?.wire,
        "mode_epoch" to state.modeEpoch,
        "call" to when (state.callGate) {
            SpiralAgentCallGate.LIVE -> "live"
            SpiralAgentCallGate.WAITING -> "waiting"
            null -> JsonNull
        },
        "recording" to state.isRecording,
        "holds_recording" to state.holdsRecording,
        "summary" to state.isSummaryArmed,
        "conversation" to state.isConversationActive,
        "translation" to state.translation.let { translation ->
            mapOf(
                "active" to translation.isActive,
                "style" to translation.style?.wire,
                "source" to when (translation.source) {
                    SpiralTranslationSource.OVERRIDE -> "override"
                    SpiralTranslationSource.ROOM_TOOL -> "room_tool"
                    null -> null
                },
                "for_language" to translation.forLanguage,
                "pocket" to translation.pocket,
                "owner" to translation.owner,
                "lanes" to translation.lanes.map { listOf(it.speaker, it.language) },
                "stopped" to translation.stoppedReason?.wire,
                "languages" to translation.languages,
                "produced" to translation.producedLanguages,
                "standby" to translation.isStandby,
                "limit" to translation.isStoppedByLimit,
            )
        },
    )
}
