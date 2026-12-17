/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The agent's state document (backend ADR-0071 D8, ADR-0094 A.6, iOS `SpiralAgentStateReader`): published in its
 * LiveKit participant attributes under [AGENT_STATE_ATTRIBUTE], it reaches every device and leaves with the agent.
 * Parsing is fail-soft: a malformed document makes the participant an ordinary one, never a broken screen.
 */
const val AGENT_STATE_ATTRIBUTE = "spiral.agent.state"

/** One lane (ADR-0094 D2): [speaker]'s voice in [language]. */
data class TranslationLane(val speaker: String, val language: String)

/** What an agent's translation function claims. v1 plays no translation; the claim decides which lanes are stale. */
data class TranslationClaim(
    val isActive: Boolean = false,
    val lanes: List<TranslationLane> = emptyList(),
) {
    /** The languages it produces now. */
    val producedLanguages: List<String>
        get() = if (isActive) lanes.map { it.language }.distinct().sorted() else emptyList()
}

enum class AgentLifecycle { LIVE, LEAVING }

/** What an agent's document claims. */
data class AgentClaim(
    /** A lifecycle this build doesn't know (a newer runtime's) reads as live. */
    val lifecycle: AgentLifecycle,
    /** REC: a `recording` function that is active (W7 § 4.11). */
    val isRecording: Boolean,
    val translation: TranslationClaim,
)

/** The document as published, when it is a valid one: a JSON object with `agent` true, a numeric `v` and a string `lifecycle`. */
fun agentDocument(attributes: Map<String, String>): String? = document(attributes)?.first

/** What the agent's document claims; null when there is no valid document, so the participant isn't an agent by it. */
fun agentClaim(attributes: Map<String, String>): AgentClaim? {
    val doc = document(attributes)?.second ?: return null
    val functions = (doc["functions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val lifecycle = when (doc.string("lifecycle")) {
        "leaving" -> AgentLifecycle.LEAVING
        else -> AgentLifecycle.LIVE
    }
    return AgentClaim(
        lifecycle = lifecycle,
        isRecording = functions.any { it.string("kind") == "recording" && it.bool("active") == true },
        translation = translationClaim(functions),
    )
}

private fun translationClaim(functions: List<JsonObject>): TranslationClaim {
    val function = functions.firstOrNull { it.string("kind") == "translation" } ?: return TranslationClaim()
    val lanes = (function["lanes"] as? JsonArray).orEmpty().mapNotNull { lane ->
        val o = lane as? JsonObject ?: return@mapNotNull null
        val speaker = o.string("speaker")
        val language = o.string("language")
        // A lane's input is "voice"; one this build doesn't know isn't a lane it can hear.
        if (speaker == null || language == null || o.string("input") != "voice") null else TranslationLane(speaker, language)
    }
    return TranslationClaim(isActive = function.bool("active") == true, lanes = lanes)
}

private fun document(attributes: Map<String, String>): Pair<String, JsonObject>? {
    val raw = attributes[AGENT_STATE_ATTRIBUTE]?.takeIf { it.isNotEmpty() } ?: return null
    val parsed = try {
        Json.parseToJsonElement(raw) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: return null
    val isAgent = parsed.bool("agent") == true
    val hasVersion = (parsed["v"] as? JsonPrimitive)?.let { !it.isString && it.content.toDoubleOrNull() != null } == true
    // Every document names its lifecycle (decision 97): one that doesn't is malformed, not live.
    val hasLifecycle = parsed.string("lifecycle") != null
    return if (isAgent && hasVersion && hasLifecycle) raw to parsed else null
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
