/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** The vectors of W3 § 20 and A15 § 5.3, as they stand there. [count] is how many there have to be: a lost one doesn't pass. */
internal fun vectors(name: String, count: Int): JsonArray {
    val stream = checkNotNull(object {}.javaClass.getResourceAsStream("/vectors/$name.json")) { "No vectors $name" }
    val vectors = Json.parseToJsonElement(stream.use { it.reader().readText() }).jsonArray
    check(vectors.size == count) { "$name has ${vectors.size} vectors, not $count" }
    return vectors
}

internal fun objectVectors(name: String, count: Int): List<JsonObject> = vectors(name, count).map { it.jsonObject }

internal fun JsonObject.value(key: String): JsonElement? = get(key)?.takeUnless { it is JsonNull }

internal fun JsonObject.textOrNull(key: String): String? = (value(key) as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.longOrNull(key: String): Long? = value(key)?.jsonPrimitive?.long

internal fun JsonObject.flag(key: String): Boolean = value(key)?.jsonPrimitive?.boolean ?: false

internal fun JsonObject.texts(key: String): List<String> = value(key)?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()

internal fun JsonArray.numbers(): List<Double?> = map { if (it is JsonNull) null else it.jsonPrimitive.double }
