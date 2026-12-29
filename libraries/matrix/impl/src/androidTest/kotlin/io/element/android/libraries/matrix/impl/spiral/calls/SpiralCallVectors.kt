/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.matrix.rustcomponents.sdk.SpiralAgentCallGate
import org.matrix.rustcomponents.sdk.SpiralAgentLifecycle
import org.matrix.rustcomponents.sdk.SpiralAgentState
import org.matrix.rustcomponents.sdk.SpiralAgentStopReason
import org.matrix.rustcomponents.sdk.SpiralAgentTranslation
import org.matrix.rustcomponents.sdk.SpiralCallAgentDocument
import org.matrix.rustcomponents.sdk.SpiralCallLink
import org.matrix.rustcomponents.sdk.SpiralCallRoster
import org.matrix.rustcomponents.sdk.SpiralCallRosterMemory
import org.matrix.rustcomponents.sdk.SpiralTranslationLane
import org.matrix.rustcomponents.sdk.SpiralTranslationStyle
import java.security.MessageDigest

/** How the SDK runs its call vectors (`crates/spiral-platform/tests/call.rs`), in Kotlin: an area's cases against the bindings. */
internal class CallVectorArea(val name: String, val count: Int, val run: (JsonObject) -> String?)

/** Runs every case of [file], area by area; each area's count and the file's own sum are the SDK's, so none is skipped unseen. */
internal fun runCallVectors(file: String, sha256: String, vararg areas: CallVectorArea) {
    val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("vectors/$file").use { it.readBytes() }
    // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a, which Kotlin SDK 26.12.17-spiral.19 was built from
    assertThat(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }).isEqualTo(sha256)
    val cases = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    val failures = areas.flatMap { area ->
        val own = cases.filter { it.text("area") == area.name }
        assertWithMessage("${area.name}: the count").that(own).hasSize(area.count)
        own.mapNotNull { case -> area.run(case)?.let { "${area.name} «${case.text("name")}»: $it" } }
    }
    assertWithMessage("a case is in an area no test runs").that(areas.sumOf { it.count }).isEqualTo(cases.size)
    assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
}

/** What differed, or null; of [got], only what [expected] names. */
internal fun differs(what: String, got: Any?, expected: JsonElement?): String? {
    val wanted = expected ?: JsonNull
    val named = onlyNamed(json(got), wanted)
    return if (named == wanted) null else "$what: got $named, expected $wanted"
}

internal fun json(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is Boolean -> JsonPrimitive(value)
    is ULong -> JsonPrimitive(value.toLong())
    is UInt -> JsonPrimitive(value.toLong())
    is Number -> JsonPrimitive(value)
    is String -> JsonPrimitive(value)
    is Map<*, *> -> JsonObject(value.entries.associate { (key, item) -> key as String to json(item) })
    is Iterable<*> -> JsonArray(value.map(::json))
    else -> error("$value isn't a vector's value")
}

private fun onlyNamed(got: JsonElement, expected: JsonElement): JsonElement = when {
    got is JsonObject && expected is JsonObject -> JsonObject(expected.mapValues { (key, wanted) -> onlyNamed(got[key] ?: JsonNull, wanted) })
    got is JsonArray && expected is JsonArray && got.size == expected.size -> JsonArray(got.zip(expected, ::onlyNamed))
    else -> got
}

internal fun JsonElement?.orNull(): JsonElement? = takeUnless { it == null || it is JsonNull }

internal fun JsonElement?.string(): String? = orNull()?.jsonPrimitive?.contentOrNull

internal fun JsonObject.textOrNull(field: String): String? = this[field].string()

internal fun JsonObject.text(field: String): String = checkNotNull(textOrNull(field)) { "$this has no $field" }

internal fun JsonObject.flag(field: String, default: Boolean = false): Boolean = this[field].orNull()?.jsonPrimitive?.booleanOrNull ?: default

internal fun JsonObject.flagOrNull(field: String): Boolean? = this[field].orNull()?.jsonPrimitive?.booleanOrNull

internal fun JsonObject.timeOrNull(field: String): ULong? = this[field].orNull()?.jsonPrimitive?.longOrNull?.toULong()

internal fun JsonObject.time(field: String): ULong = timeOrNull(field) ?: 0u

internal fun JsonObject.items(field: String): List<JsonElement> = this[field].orNull()?.jsonArray.orEmpty()

internal fun JsonObject.strings(field: String): List<String> = items(field).map { it.jsonPrimitive.content }

/** A document as a vector writes it: an object, its raw text, or null. */
internal fun documentText(value: JsonElement?): String? = when (val document = value.orNull()) {
    null -> null
    is JsonPrimitive -> document.content
    else -> document.toString()
}

internal fun lane(value: JsonElement) = SpiralTranslationLane(value.jsonArray[0].jsonPrimitive.content, value.jsonArray[1].jsonPrimitive.content)

/** A translation's facts; what Rust derives from them is left empty, as it reads it again itself. */
internal fun aTranslation(
    isActive: Boolean,
    lanes: List<SpiralTranslationLane>,
    style: SpiralTranslationStyle? = null,
    owner: String? = null,
    forLanguage: String? = null,
    stoppedReason: SpiralAgentStopReason? = null,
) = SpiralAgentTranslation(
    isActive = isActive,
    style = style,
    source = null,
    forLanguage = forLanguage,
    pocket = null,
    owner = owner,
    lanes = lanes,
    stoppedReason = stoppedReason,
    languages = emptyList(),
    producedLanguages = emptyList(),
    isStandby = false,
    isStoppedByLimit = false,
)

internal fun anAgentState(
    translation: SpiralAgentTranslation,
    lifecycle: SpiralAgentLifecycle = SpiralAgentLifecycle.LIVE,
    leavingReason: SpiralAgentStopReason? = null,
) = SpiralAgentState(
    lifecycle = lifecycle,
    leavingReason = leavingReason,
    modeEpoch = null,
    callGate = SpiralAgentCallGate.LIVE,
    isRecording = false,
    holdsRecording = false,
    isSummaryArmed = false,
    isConversationActive = false,
    translation = translation,
)

internal val SpiralAgentStopReason.wire: String
    get() = when (this) {
        SpiralAgentStopReason.OWNER_STOPPED -> "owner_stopped"
        SpiralAgentStopReason.OWNER_LEFT -> "owner_left"
        SpiralAgentStopReason.AI_LIMIT -> "ai_limit"
        SpiralAgentStopReason.TRANSLATION_PAUSED -> "translation_paused"
        SpiralAgentStopReason.CALL_CAP -> "call_cap"
        SpiralAgentStopReason.ENDED -> "ended"
    }

internal fun stopReason(wire: String) = SpiralAgentStopReason.entries.firstOrNull { it.wire == wire } ?: SpiralAgentStopReason.ENDED

internal val SpiralTranslationStyle.wire: String
    get() = when (this) {
        SpiralTranslationStyle.CONSECUTIVE -> "consecutive"
        SpiralTranslationStyle.SIMULTANEOUS -> "simultaneous"
    }

/** A roster as the SDK's runner makes one: what isn't named is empty. */
internal fun aRoster(
    link: SpiralCallLink = SpiralCallLink.UP,
    agents: List<String> = emptyList(),
    documents: List<SpiralCallAgentDocument> = emptyList(),
    speakers: List<String> = emptyList(),
    languages: Map<String, String> = emptyMap(),
) = SpiralCallRoster(link, agents, documents, speakers, languages)

/** The default record. */
internal fun freshRosterMemory() = SpiralCallRosterMemory(nowMs = 0u, agents = emptyList(), link = SpiralCallLink.CONNECTING, keptUntilMs = null)
