/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import java.security.MessageDigest

/** The blocks of W5 § 13. Each is a copy, so its hash says whether it still is the file it was. */
internal fun vectors(name: String, sha256: String): List<JsonObject> {
    val stream = checkNotNull(object {}.javaClass.getResourceAsStream("/vectors/$name")) { "No vectors $name" }
    val bytes = stream.use { it.readBytes() }
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    check(hash == sha256) { "$name is not the copied file: $hash" }
    return (Json.parseToJsonElement(bytes.decodeToString()) as JsonArray).map { it as JsonObject }
}

internal fun JsonObject.text(key: String): String? = get(key).primitive?.contentOrNull

internal fun JsonObject.flag(key: String): Boolean? = get(key).primitive?.boolean

internal fun JsonObject.number(key: String): Double? = get(key).primitive?.double

internal val JsonElement?.primitive: JsonPrimitive? get() = this?.takeIf { it !is JsonNull } as? JsonPrimitive
