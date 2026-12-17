/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A value of another type than the one asked for counts as missing.

internal fun parseJsonObject(text: String): JsonObject? = try {
    Json.parseToJsonElement(text) as? JsonObject
} catch (_: SerializationException) {
    null
}

internal val JsonElement.stringOrNull: String?
    get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.string(key: String): String? = get(key)?.stringOrNull

/** Trimmed; null when there is nothing else in it. */
internal fun JsonObject.text(key: String): String? = string(key)?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonObject.id(key: String, sigil: Char): String? = string(key)?.takeIf { it.startsWith(sigil) }

/** Null when one of them isn't a string. */
internal fun JsonObject.strings(key: String): List<String>? {
    val elements = get(key) as? JsonArray ?: return null
    return elements.mapNotNull { it.stringOrNull }.takeIf { it.size == elements.size }
}
