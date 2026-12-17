/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

internal fun vectors(name: String): JsonElement {
    val stream = checkNotNull(object {}.javaClass.getResourceAsStream("/vectors/$name")) { "No vectors $name" }
    return Json.parseToJsonElement(stream.use { it.reader().readText() })
}

internal val JsonElement?.text: String?
    get() = if (this == null || this is JsonNull) null else (this as JsonPrimitive).contentOrNull

internal val JsonElement?.flag: Boolean?
    get() = if (this == null || this is JsonNull) null else jsonPrimitive.boolean

internal val JsonElement?.number: Int?
    get() = if (this == null || this is JsonNull) null else jsonPrimitive.int

internal val JsonElement.rows: List<JsonArray>
    get() = jsonArray.map { it.jsonArray }
