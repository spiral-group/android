/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.SpiralAgentOverrides
import org.matrix.rustcomponents.sdk.SpiralCallLink
import org.matrix.rustcomponents.sdk.SpiralCallListening
import org.matrix.rustcomponents.sdk.SpiralCallListeningInputs
import org.matrix.rustcomponents.sdk.SpiralCallListeningMemory
import org.matrix.rustcomponents.sdk.SpiralCallRoster
import org.matrix.rustcomponents.sdk.SpiralCallRosterInputs
import org.matrix.rustcomponents.sdk.SpiralCapsuleEvent
import org.matrix.rustcomponents.sdk.SpiralListeningFollowMemory
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverInputs
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverMemory
import org.matrix.rustcomponents.sdk.SpiralRecordingRefusal
import org.matrix.rustcomponents.sdk.SpiralTranslationInputs
import org.matrix.rustcomponents.sdk.SpiralTranslationState
import org.matrix.rustcomponents.sdk.SpiralTranslationStopMemory
import org.matrix.rustcomponents.sdk.spiralAgentStateParse
import org.matrix.rustcomponents.sdk.spiralCallAgentLive
import org.matrix.rustcomponents.sdk.spiralCallAgentShown
import org.matrix.rustcomponents.sdk.spiralCallCapsuleEvents
import org.matrix.rustcomponents.sdk.spiralCallListening
import org.matrix.rustcomponents.sdk.spiralCallListeningFollow
import org.matrix.rustcomponents.sdk.spiralCallListeningPick
import org.matrix.rustcomponents.sdk.spiralCallNothingToTranslate
import org.matrix.rustcomponents.sdk.spiralCallPillAgent
import org.matrix.rustcomponents.sdk.spiralCallRecordingCover
import org.matrix.rustcomponents.sdk.spiralCallRoster
import org.matrix.rustcomponents.sdk.spiralCallTranslationState
import org.matrix.rustcomponents.sdk.spiralCallTranslationStops

/**
 * call-roster.json (spiral.9): who is effectively in the call, alone and with everything that reads it, in the order the app asks
 * (`RustSpiralCallTranslation`). It follows the SDK's `tests/call_rules/roster.rs`.
 */
@RunWith(AndroidJUnit4::class)
class SpiralCallRosterVectorsTest {
    /** The documents the participants name. */
    private val documents: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("vectors/$FILE").use { it.readBytes() }
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("documents").jsonObject
    }

    @Test
    fun rustGivesEveryCaseTheAgreedAnswer() = runCallVectors(
        FILE,
        "9eec1c625d8a10d5207fe94d7c99847ee8d565397fa443feadb1da1be2c54c90",
        CallVectorArea("roster", 31, ::runRoster),
        CallVectorArea("reconnect", 42, ::runReconnect),
        CallVectorArea("recording", 25, ::runRecording),
    )

    private fun runRoster(case: JsonObject): String? {
        val live = Live()
        var memory = freshRosterMemory()
        for (step in case.items("steps").map { it.jsonObject }) {
            val fold = spiralCallRoster(memory, live.step(step), step.time("now"))
            val got = fold.roster.json() +
                ("next_look_at_ms" to fold.nextLookAtMs) +
                ("keeps_missing" to listOf(fold.isKeepingTheMissing, fold.keepsTheMissingUntilMs))
            differs("at ${step["now"]}", got, step["out"])?.let { return it }
            memory = fold.memory
        }
        return null
    }

    private fun runReconnect(case: JsonObject): String? {
        val live = Live()
        val folds = Folds()
        for (step in case.items("steps").map { it.jsonObject }) {
            val rosterInputs = live.step(step)
            val got = folds.look(step, rosterInputs, live.listening()) ?: continue
            differs("at ${step["now"]}", got, step["out"])?.let { return it }
        }
        return null
    }

    /** REC and the cover, beside what my own agent is shown as with my tap: a tap is no fact of the call. */
    private fun runRecording(case: JsonObject): String? {
        val live = Live()
        var rosterMemory = freshRosterMemory()
        var memory = SpiralRecordingCoverMemory(0u, null, false, null, emptyList())
        for (step in case.items("steps").map { it.jsonObject }) {
            val now = step.time("now")
            val fold = spiralCallRoster(rosterMemory, live.step(step), now)
            rosterMemory = fold.memory
            val inputs = SpiralRecordingCoverInputs(
                ownAgents = OWN_AGENTS.takeUnless { step.flag("own_unknown") },
                people = emptyList(),
                refusal = step["refusal"].orNull()?.jsonArray?.let { (agent, owner, at) ->
                    SpiralRecordingRefusal(agent.string(), owner.string(), checkNotNull(at.string()).toULong())
                },
            )
            val covered = spiralCallRecordingCover(memory, fold.roster, inputs, now)
            memory = covered.memory
            val mine = spiralCallAgentLive(fold.roster, MINE, isSpeaking = false, ownUserId = ME)
            val tap = SpiralAgentOverrides(
                languages = null,
                recording = step["tap"].orNull()?.let { step.flag("tap") },
                summary = null,
                conversation = null,
                isLeaving = false,
            )
            val got = mapOf(
                "recording" to covered.isRecording,
                "mine_shown" to spiralCallAgentShown(fold.roster, mine, tap, isAnswered = true, isFaltered = false, hasDeliveryFailure = false).isRecording,
                "cover" to covered.cover?.agent,
            )
            differs("at ${step["now"]}", got, step["out"])?.let { return it }
        }
        return null
    }

    /** A look's live facts: a step changes what it names and leaves the rest as it was. */
    private inner class Live {
        private val facts = mutableMapOf<String, JsonElement>(
            "me" to JsonPrimitive(ME),
            "encrypted" to JsonPrimitive(false),
            "choice" to JsonNull,
            "link" to JsonPrimitive("up"),
            "memberships" to json(emptyList<Any>()),
            "participants" to json(emptyList<Any>()),
            "tracks" to json(emptyList<Any>()),
        )

        fun step(step: JsonObject): SpiralCallRosterInputs {
            facts += step.filterKeys { it in facts }
            val live = listening()
            return SpiralCallRosterInputs(
                ownUserId = ME,
                link = SpiralCallLink.valueOf(checkNotNull(facts["link"].string()).uppercase()),
                memberships = live.memberships,
                participants = live.participants,
            )
        }

        fun listening(): SpiralCallListeningInputs {
            val participants = facts.getValue("participants").jsonArray.map { it.jsonObject }.map { participant ->
                // A document's name, or the document's own raw text
                JsonObject(participant + ("state" to (documents[participant.textOrNull("state")] ?: participant["state"] ?: JsonNull)))
            }
            return listeningInputs(JsonObject(facts + ("participants" to json(participants))))
        }
    }

    private fun SpiralCallRoster.json(): Map<String, Any?> = mapOf(
        "link" to link.name.lowercase(),
        "agents" to agents,
        "documents" to documents.map { document ->
            val name = this@SpiralCallRosterVectorsTest.documents.entries.firstOrNull { spiralAgentStateParse(it.value.toString()) == document.state }
            listOf(document.userId, name?.key)
        },
        "speakers" to speakers,
        "languages" to languages.entries.sortedBy { it.key }.map { listOf(it.key, it.value) },
    )

    /** One memory of every fold through a case's steps. */
    private class Folds {
        private var rosterMemory = freshRosterMemory()
        private var stopMemory = SpiralTranslationStopMemory(serial = 0u, producing = emptyList())
        private var follow = SpiralListeningFollowMemory(0u, null, null, null, null, null)
        private var listening = SpiralCallListeningMemory(0u, emptyList(), emptyList())
        private var cover = SpiralRecordingCoverMemory(0u, null, false, null, emptyList())
        private var previous: SpiralTranslationState? = null

        /** Null at a step that looks at the roster alone. */
        fun look(step: JsonObject, inputs: SpiralCallRosterInputs, live: SpiralCallListeningInputs): Map<String, Any?>? {
            val now = step.time("now")
            val fold = spiralCallRoster(rosterMemory, inputs, now)
            rosterMemory = fold.memory
            val roster = fold.roster
            if (step.flag("roster_only")) return null

            val stops = spiralCallTranslationStops(stopMemory, roster)
            stopMemory = stops.memory
            if ("pick" in step) follow = spiralCallListeningPick(follow, step.textOrNull("pick"), previous?.options.orEmpty(), now).memory
            val next = state(step, roster)
            val intended = roster.documents.firstOrNull { it.userId == MINE }?.state?.translation?.languages.orEmpty()
            val followed = spiralCallListeningFollow(follow, previous, next, intended, now)
            follow = followed.memory
            val events = previous?.let { spiralCallCapsuleEvents(it, next, stops.newStops, it.listeningLanguage ?: follow.droppedLanguage, OWN_AGENTS) }
            if (previous != null && stops.newStops.isNotEmpty()) follow = follow.copy(droppedLanguage = null)
            val shown = state(step, roster)
            previous = shown

            val heard = spiralCallListening(live.copy(choice = follow.choice), roster, listening, now)
            listening = heard.memory
            val covered = spiralCallRecordingCover(cover, roster, SpiralRecordingCoverInputs(OWN_AGENTS, people = emptyList(), refusal = null), now)
            cover = covered.memory
            return mapOf(
                "cover" to covered.cover?.let { listOf(it.agent, it.phase.name.lowercase()) },
                "next_look_at_ms" to listOfNotNull(fold.nextLookAtMs, followed.nextLookAtMs, heard.nextLookAtMs, covered.nextLookAtMs).minOrNull(),
            ) + shownJson(roster, shown, events.orEmpty()) + heard.shownJson()
        }

        private fun state(step: JsonObject, roster: SpiralCallRoster) = spiralCallTranslationState(
            roster,
            SpiralTranslationInputs(
                ownUserId = ME,
                myLanguage = step.textOrNull("my_language") ?: "uk",
                ownAgents = OWN_AGENTS,
                choice = follow.choice,
                heldLanguage = follow.takeoverLanguage,
                stoppedLanguages = step.strings("stopped"),
                seenLanguages = emptyList(),
                block = null,
                isPrivateCall = false,
                canProduceMyLanguage = true,
                isLanguageChosen = false,
                isOwnTranslating = false,
                isAssistantsListRead = false,
            ),
        )

        private fun shownJson(roster: SpiralCallRoster, state: SpiralTranslationState, events: List<SpiralCapsuleEvent>) = mapOf(
            "choice" to follow.choice,
            "held" to follow.takeoverLanguage,
            "events" to events.map { it.json() },
            "state" to state.json(),
            "nothing_to_translate" to spiralCallNothingToTranslate("en", roster, ME),
            "pill" to spiralCallPillAgent(roster, OWN_AGENTS, state)?.let { agent ->
                val live = spiralCallAgentLive(roster, agent, isSpeaking = false, ownUserId = ME)
                val overrides = SpiralAgentOverrides(languages = null, recording = null, summary = null, conversation = null, isLeaving = false)
                val shown = spiralCallAgentShown(roster, live, overrides, isAnswered = true, isFaltered = false, hasDeliveryFailure = false)
                listOf(agent, shown.event.vector())
            },
        )

        private fun SpiralCallListening.shownJson() = mapOf(
            "ducked" to duckedSpeakers,
            "unaired" to unairedSpeakers,
            "faltered" to falteredSpeakers,
            "gains" to trackGains.map { listOf(it.sid, it.rounded) },
        )
    }

    private companion object {
        const val FILE = "call-roster.json"
        const val ME = "@me:h"
        const val MINE = "@assistant-me:h"
        val OWN_AGENTS = listOf(MINE)
    }
}
