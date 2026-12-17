/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Test

/** W7 § 14's `derive`, `departed`, `trackExcluded`, `agentDocument` and `signalBars`, row by row. */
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
                out["human"]?.let { check("human", derived.presence.human, it.flag) }
                out["authorizedHuman"]?.let { check("authorizedHuman", derived.presence.authorizedHuman, it.flag) }
                out["agent"]?.let { check("agent", derived.presence.agent, it.flag) }
                out["authorizedAgent"]?.let { check("authorizedAgent", derived.presence.authorizedAgent, it.flag) }
                out["humanOnTransport"]?.let { check("humanOnTransport", derived.presence.sfuHuman, it.flag) }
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
    fun `a track is excluded by the plan's rules`() {
        val rows = w7.getValue("trackExcluded").rows
        assertWithMessage("rows").that(rows).hasSize(9)
        for ((i, row) in rows.withIndex()) {
            val publisher = "@pub:s.org:P"
            val name = row["name"].text!!
            val kind = TrackKind.valueOf(constant(row["kind"].text!!))
            val source = row["source"].text?.let { TrackSource.valueOf(constant(it)) } ?: TrackSource.UNKNOWN
            val document = if (row["listed"].flag == true) mapOf(AGENT_STATE_ATTRIBUTE to listingDocument(name).toString()) else emptyMap()
            val track = TransportTrack(publisher, name, kind = kind, trackId = "T", source = source)
            val inputs = DerivationInputs(
                ownIdentity = ME,
                memberships = if (row["authorized"].flag == true) listOf(membership(publisher)) else emptyList(),
                transportParticipants = listOf(TransportParticipant(publisher, attributes = document)),
                transportTracks = listOf(track),
            )
            val excluded = derive(inputs).subscriptionPlan.isTrackExcluded(publisher, name, kind, "T", source)
            assertWithMessage("trackExcluded row $i $row").that(excluded).isEqualTo(row["out"].flag)
        }
    }

    @Test
    fun `an agent's document is valid only with its marks`() {
        val rows = w7.getValue("agentDocument").rows
        assertWithMessage("rows").that(rows).hasSize(6)
        for ((i, row) in rows.withIndex()) {
            val attributes = mapOf(AGENT_STATE_ATTRIBUTE to row["attr"].text!!)
            val valid = row["valid"].flag!!
            assertWithMessage("agentDocument row $i").that(agentDocument(attributes) != null).isEqualTo(valid)
            assertWithMessage("agentClaim row $i").that(agentClaim(attributes) != null).isEqualTo(valid)
            row["recording"].flag?.let { assertWithMessage("recording row $i").that(agentClaim(attributes)?.isRecording).isEqualTo(it) }
        }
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
    fun `a newer lifecycle reads as live and the leaving one as leaving`() {
        fun claim(lifecycle: String) = agentClaim(mapOf(AGENT_STATE_ATTRIBUTE to """{"v":7,"agent":true,"lifecycle":"$lifecycle"}"""))
        assertWithMessage("napping").that(claim("napping")?.lifecycle).isEqualTo(AgentLifecycle.LIVE)
        assertWithMessage("leaving").that(claim("leaving")?.lifecycle).isEqualTo(AgentLifecycle.LEAVING)
        assertWithMessage("broken JSON").that(agentClaim(mapOf(AGENT_STATE_ATTRIBUTE to "{\"v\":"))).isNull()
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
    )

    /** A document whose translation function lists the lane [trackName] names. */
    private fun listingDocument(trackName: String) = buildJsonObject {
        put("v", 6)
        put("agent", true)
        put("lifecycle", "live")
        putJsonArray("functions") {
            add(
                buildJsonObject {
                    put("kind", "translation")
                    put("active", true)
                    put(
                        "lanes",
                        buildJsonArray {
                            translationLanguage(trackName)?.let { language ->
                                add(
                                    buildJsonObject {
                                        put("speaker", translationSpeaker(trackName) ?: "@bob:s.org")
                                        put("input", "voice")
                                        put("language", language)
                                    }
                                )
                            }
                        },
                    )
                }
            )
        }
    }
}
