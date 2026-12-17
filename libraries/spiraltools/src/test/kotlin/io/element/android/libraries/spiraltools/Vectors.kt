/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiraltools

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * W6 § 14's language vectors (A14: language names and search stay the app's). The rest of W6 § 14 moved to the SDK's own vectors
 * (`crates/spiral-platform/tests/vectors/room-tools.json`), which hold the rules.
 */
private val languages: JsonObject by lazy {
    val stream = checkNotNull(object {}.javaClass.getResourceAsStream("/vectors/languages.json")) { "No vectors" }
    Json.parseToJsonElement(stream.use { it.reader().readText() }).jsonObject
}

/** The vectors under [name], as many as were counted by hand: none is skipped. */
internal fun vectors(name: String, count: Int): List<JsonObject> =
    languages.getValue(name).jsonArray.map { it.jsonObject }.also { assertThat(it).hasSize(count) }

internal fun JsonObject.text(key: String): String? = getValue(key).let { if (it is JsonNull) null else (it as JsonPrimitive).content }

internal fun JsonObject.requireText(key: String): String = checkNotNull(text(key)) { "No $key in $this" }

internal fun JsonObject.flag(key: String): Boolean = getValue(key).jsonPrimitive.boolean

internal fun JsonObject.number(key: String): Int = getValue(key).jsonPrimitive.int

internal fun JsonObject.texts(key: String): List<String> = getValue(key).texts

internal val JsonElement.texts: List<String> get() = jsonArray.map { (it as JsonPrimitive).content }
