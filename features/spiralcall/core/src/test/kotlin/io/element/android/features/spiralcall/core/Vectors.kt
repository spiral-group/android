/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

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

/** A vector file from the test resources: `call-vectors.json` is W7 § 14 verbatim, `call-lifecycle-vectors.json` K1–K3 § 5.4. */
internal fun vectors(name: String): JsonObject {
    val stream = checkNotNull(object {}.javaClass.getResourceAsStream("/$name")) { "No vectors $name" }
    return Json.parseToJsonElement(stream.use { it.reader().readText() }).jsonObject
}

/** The W7 vectors' `me`. */
internal const val ME = "@alice:s.org:A"

internal val JsonElement?.text: String?
    get() = if (this == null || this is JsonNull) null else (this as JsonPrimitive).contentOrNull

internal val JsonElement?.flag: Boolean?
    get() = if (this == null || this is JsonNull) null else jsonPrimitive.boolean

internal val JsonElement?.whole: Long?
    get() = if (this == null || this is JsonNull) null else jsonPrimitive.long

internal val JsonElement?.real: Double?
    get() = if (this == null || this is JsonNull) null else jsonPrimitive.double

internal val JsonElement?.texts: List<String>
    get() = if (this == null || this is JsonNull) emptyList() else jsonArray.map { checkNotNull(it.text) }

internal val JsonElement.rows: List<JsonObject>
    get() = jsonArray.map { it.jsonObject }

internal val JsonElement.pairs: List<JsonArray>
    get() = jsonArray.map { it.jsonArray }

/** "COULD_NOT_JOIN" from "couldNotJoin". */
internal fun constant(camel: String): String = camel.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()
