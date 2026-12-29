/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.SpiralAgentLifecycle
import org.matrix.rustcomponents.sdk.SpiralAgentState
import org.matrix.rustcomponents.sdk.SpiralCallAgentDocument
import org.matrix.rustcomponents.sdk.SpiralCallRoster
import org.matrix.rustcomponents.sdk.SpiralCapsuleEvent
import org.matrix.rustcomponents.sdk.SpiralListeningFollowMemory
import org.matrix.rustcomponents.sdk.SpiralProducingAgent
import org.matrix.rustcomponents.sdk.SpiralTranslateMenuItem
import org.matrix.rustcomponents.sdk.SpiralTranslationInputs
import org.matrix.rustcomponents.sdk.SpiralTranslationLane
import org.matrix.rustcomponents.sdk.SpiralTranslationState
import org.matrix.rustcomponents.sdk.SpiralTranslationStop
import org.matrix.rustcomponents.sdk.SpiralTranslationStopKind
import org.matrix.rustcomponents.sdk.SpiralTranslationStopMemory
import org.matrix.rustcomponents.sdk.SpiralTranslationStyle
import org.matrix.rustcomponents.sdk.spiralCallCapsuleEventIsStale
import org.matrix.rustcomponents.sdk.spiralCallCapsuleEvents
import org.matrix.rustcomponents.sdk.spiralCallListeningFollow
import org.matrix.rustcomponents.sdk.spiralCallListeningPick
import org.matrix.rustcomponents.sdk.spiralCallNothingToTranslate
import org.matrix.rustcomponents.sdk.spiralCallSpokenLanguageEvent
import org.matrix.rustcomponents.sdk.spiralCallTranslationState
import org.matrix.rustcomponents.sdk.spiralCallTranslationStops

/** call-translation.json (R6): what a person can hear, the choice and its hold, the stops and the capsule, through the SDK's bindings. */
@RunWith(AndroidJUnit4::class)
class SpiralCallTranslationVectorsTest {
    @Test
    fun rustGivesEveryCaseTheAgreedAnswer() = runCallVectors(
        "call-translation.json",
        "8a37a3c196ea74896c0d9970438dd6d5e916909c7b3efa082c025ef243b19e8d",
        CallVectorArea("state", 28) { differs("state", stateOf(it, "inputs").json(), it["out"]) },
        CallVectorArea("nothingToTranslate", 9, ::runNothing),
        CallVectorArea("stops", 14, ::runStops),
        CallVectorArea("capsule", 7, ::runCapsule),
        CallVectorArea("spoken", 6) { case ->
            differs("event", spiralCallSpokenLanguageEvent(stateOf(case, "inputs"), case.textOrNull("announced"), case.flag("chosen"))?.json(), case["out"])
        },
        CallVectorArea("stale", 4) { case ->
            differs("stale", spiralCallCapsuleEventIsStale(event(case.getValue("event").jsonObject), stateOf(case, "inputs")), case["out"])
        },
        CallVectorArea("follow", 23, ::runFollow),
    )

    private fun stateOf(case: JsonObject, field: String) = translationState(case.getValue(field).jsonObject)

    private fun runNothing(case: JsonObject): String? = differs(
        "nothing",
        spiralCallNothingToTranslate(
            language = case.text("language"),
            roster = aRoster(
                agents = case.strings("agents"),
                speakers = case.strings("speakers"),
                languages = case.getValue("languages").jsonObject.mapValues { (_, language) -> checkNotNull(language.string()) },
            ),
            ownUserId = case.textOrNull("me") ?: ME,
        ),
        case["out"],
    )

    private fun runStops(case: JsonObject): String? {
        val given = case["memory"].orNull()?.jsonObject
        var memory = SpiralTranslationStopMemory(
            serial = given?.time("serial") ?: 0u,
            producing = given?.items("producing").orEmpty().map { it.jsonArray }.map { (agent, owner, lanes) ->
                SpiralProducingAgent(checkNotNull(agent.string()), owner.string(), lanes.jsonArray.map(::lane))
            },
        )
        val stops = mutableListOf<SpiralTranslationStop>()
        for (step in case.strings("steps")) {
            val roster = aRoster(documents = listOfNotNull(stepDocument(step)?.let { SpiralCallAgentDocument(PRODUCER, it) }))
            val answer = spiralCallTranslationStops(memory, roster)
            memory = answer.memory
            stops += answer.newStops
        }
        case["full"].orNull()?.let { return differs("stops", stops.map { stop -> stop.json() }, it) }
        return differs("stops", stops.map { listOf(it.language, it.reason.wire) }, case["stops"])
    }

    /** The producer's document at a step of `stops`. */
    private fun stepDocument(step: String): SpiralAgentState? {
        fun producing(vararg lanes: Pair<String, String>, style: SpiralTranslationStyle = SpiralTranslationStyle.SIMULTANEOUS) =
            anAgentState(
                aTranslation(isActive = true, lanes = lanes.map { (speaker, language) -> SpiralTranslationLane(speaker, language) }, style, PRODUCER_OWNER)
            )
        val quiet = aTranslation(isActive = false, lanes = emptyList(), SpiralTranslationStyle.SIMULTANEOUS, PRODUCER_OWNER, forLanguage = "uk")
        return when (step) {
            "producing" -> producing("@m:h" to "uk")
            "producing two" -> producing("@m:h" to "uk", "@j:h" to "uk")
            "producing uk en" -> producing("@m:h" to "uk", "@m:h" to "en")
            "pocket" -> producing("@m:h" to "uk", style = SpiralTranslationStyle.CONSECUTIVE)
            "standby" -> anAgentState(quiet)
            "gone" -> null
            else -> {
                val (kind, reason) = step.split(":", limit = 2)
                if (kind == "stopped") {
                    anAgentState(quiet.copy(stoppedReason = stopReason(reason)))
                } else {
                    anAgentState(quiet, SpiralAgentLifecycle.LEAVING, reason.takeIf { it.isNotEmpty() }?.let(::stopReason))
                }
            }
        }
    }

    private fun runCapsule(case: JsonObject): String? {
        val events = spiralCallCapsuleEvents(
            previous = stateOf(case, "previous"),
            next = stateOf(case, "next"),
            newStops = case.items("stops").map { it.jsonObject }.map {
                SpiralTranslationStop(it.time("id"), it.text("language"), it.text("producer"), it.textOrNull("owner"), it.strings("speakers"), stopKind(it))
            },
            heardLanguage = case.textOrNull("heard"),
            ownAgents = listOf(MINE),
        )
        return differs("events", events.map { it.json() }, case["out"])
    }

    private fun runFollow(case: JsonObject): String? {
        val given = case["memory"].orNull()?.jsonObject
        var memory = SpiralListeningFollowMemory(
            nowMs = given?.time("now_ms") ?: 0u,
            choice = given?.textOrNull("choice"),
            takeoverLanguage = given?.textOrNull("takeover_language"),
            takeoverUntilMs = given?.timeOrNull("takeover_until_ms"),
            pendingListen = given?.textOrNull("pending_listen"),
            droppedLanguage = given?.textOrNull("dropped_language"),
        )
        var previous: SpiralTranslationState? = null
        for (step in case.items("steps").map { it.jsonObject }) {
            if ("pick" in step) {
                val picked = spiralCallListeningPick(memory, step.textOrNull("pick"), previous?.options.orEmpty(), step.time("now"))
                memory = picked.memory
                if (picked.nextLookAtMs != memory.takeoverUntilMs) return "the pick's next look: ${picked.nextLookAtMs}, not ${memory.takeoverUntilMs}"
            }
            step.textOrNull("pending")?.let { memory = memory.copy(pendingListen = it) }
            val derive = { with: SpiralListeningFollowMemory ->
                spiralCallTranslationState(translationRoster(step), translationInputs(step).copy(choice = with.choice, heldLanguage = with.takeoverLanguage))
            }
            val answer = spiralCallListeningFollow(memory, previous, derive(memory), step.strings("own_intended"), step.time("now"))
            memory = answer.memory
            val got = mapOf(
                "choice" to memory.choice,
                "takeover_language" to memory.takeoverLanguage,
                "takeover_until_ms" to memory.takeoverUntilMs,
                "pending_listen" to memory.pendingListen,
                "dropped_language" to memory.droppedLanguage,
                "next_look_at_ms" to answer.nextLookAtMs,
            )
            differs("at ${step["now"]}", got, step["out"])?.let { return it }
            previous = derive(memory)
        }
        return null
    }
}

private const val ME = "@me:h"
private const val MINE = "@assistant-me:h"
private const val PRODUCER = "@assistant-b:h"
private const val PRODUCER_OWNER = "@b:h"

/** The state of a roster and inputs as the vectors write them together. */
internal fun translationState(value: JsonObject) = spiralCallTranslationState(translationRoster(value), translationInputs(value))

private fun translationRoster(value: JsonObject): SpiralCallRoster {
    val people = value.items("people").map { it.jsonArray }.map { (user, language) -> checkNotNull(user.string()) to language.string() }
    val lanes = value.items("lanes").map { it.jsonArray }
    val producing = lanes.groupBy { checkNotNull(it[2].string()) }.map { (producer, own) ->
        SpiralCallAgentDocument(producer, anAgentState(aTranslation(true, own.map(::lane), SpiralTranslationStyle.SIMULTANEOUS, own.first()[3].string())))
    }
    val idle = value.items("documents").map { it.jsonArray }.map { (agent, owner) ->
        SpiralCallAgentDocument(
            checkNotNull(agent.string()),
            anAgentState(aTranslation(true, emptyList(), SpiralTranslationStyle.SIMULTANEOUS, owner.string())),
        )
    }
    return aRoster(
        agents = value.strings("agents"),
        documents = producing + idle,
        speakers = people.map { (user, _) -> user },
        languages = people.mapNotNull { (user, language) -> language?.let { user to it } }.toMap(),
    )
}

private fun translationInputs(value: JsonObject) = SpiralTranslationInputs(
    ownUserId = ME,
    myLanguage = "uk",
    ownAgents = listOf(MINE),
    choice = value.textOrNull("choice"),
    heldLanguage = value.textOrNull("held"),
    stoppedLanguages = value.strings("stopped"),
    seenLanguages = value.strings("seen"),
    block = null,
    isPrivateCall = value.flag("private"),
    canProduceMyLanguage = !value.flag("no_code"),
    isLanguageChosen = true,
    isOwnTranslating = value.flag("own_translating"),
    isAssistantsListRead = value.flag("read", default = true),
)

private val SpiralTranslationStopKind.wire: String
    get() = when (this) {
        SpiralTranslationStopKind.OWNER -> "owner"
        SpiralTranslationStopKind.OWNER_LEFT -> "ownerLeft"
        SpiralTranslationStopKind.LIMIT -> "limit"
        SpiralTranslationStopKind.ENDED -> "ended"
    }

private fun stopKind(value: JsonObject) = SpiralTranslationStopKind.entries.first { it.wire == value.text("reason") }

private fun SpiralTranslationStop.json() =
    mapOf("id" to id, "language" to language, "producer" to producer, "owner" to owner, "speakers" to speakers, "reason" to reason.wire)

internal fun SpiralCapsuleEvent.json(): Map<String, Any?> = when (this) {
    is SpiralCapsuleEvent.Available -> mapOf("kind" to "available", "language" to language, "producer" to producer, "owner" to owner)
    is SpiralCapsuleEvent.Stopped ->
        mapOf("kind" to "stopped", "language" to language, "producer" to producer, "owner" to owner, "reason" to reason.wire)
    is SpiralCapsuleEvent.ToolSwitchedOn -> mapOf("kind" to "tool_switched_on", "language" to language)
    is SpiralCapsuleEvent.OwnTranslating -> mapOf("kind" to "own_translating", "language" to language, "speakers" to speakers)
    is SpiralCapsuleEvent.TranslatingYou ->
        mapOf("kind" to "translating_you", "language" to language, "producer" to producer, "owner" to owner, "is_confirmation" to isConfirmation)
}

private fun event(value: JsonObject): SpiralCapsuleEvent {
    val language = value.text("language")
    val owner = value.textOrNull("owner")
    return when (val kind = value.text("kind")) {
        "available" -> SpiralCapsuleEvent.Available(language, value.text("producer"), owner)
        "stopped" -> SpiralCapsuleEvent.Stopped(language, value.text("producer"), owner, stopKind(value))
        "tool_switched_on" -> SpiralCapsuleEvent.ToolSwitchedOn(language)
        "own_translating" -> SpiralCapsuleEvent.OwnTranslating(language, value.strings("speakers"))
        "translating_you" -> SpiralCapsuleEvent.TranslatingYou(language, value.text("producer"), owner, value.flag("is_confirmation"))
        else -> error("no event $kind")
    }
}

private fun SpiralTranslateMenuItem.vector(): String = when (this) {
    is SpiralTranslateMenuItem.Original -> "original" + if (isSelected) "*" else ""
    is SpiralTranslateMenuItem.Track -> "track:$language" + if (isSelected) "*" else ""
    is SpiralTranslateMenuItem.Stopped -> "stopped:$language" + if (canContinue) ":continue" else ""
    is SpiralTranslateMenuItem.Own -> "own" + if (isRunning) ":running" else ""
    is SpiralTranslateMenuItem.SpokenLanguage -> "spoken:$language"
}

internal fun SpiralTranslationState.json() = mapOf(
    "visible" to isButtonVisible,
    "production" to production?.let { made -> made.speakers?.let { listOf("others") + it } ?: listOf("mine") },
    "nothing" to isNothingToTranslate,
    "alone" to isAlone,
    "own" to ownLanguage,
    "own_speakers" to ownSpeakers,
    "translator" to yourTranslator?.let { listOf(it.agent, it.owner) },
    "listening" to listeningLanguage,
    "badges" to badges,
    "new_language" to hasNewLanguage,
    "option_languages" to options.map { it.language },
    "options" to options.map {
        mapOf(
            "language" to it.language,
            "covered" to it.covered,
            "needed" to it.needed,
            "partial" to it.isPartial,
            "yours" to it.isYours,
            "new" to it.isNew,
            "producers" to it.producers,
            "owners" to it.producerOwners,
        )
    },
    "lanes" to lanes.map { listOf(it.speaker, it.language, it.producer, it.owner) },
    "stopped_tracks" to stoppedTracks,
    "menu" to menu.map { it.vector() },
)
