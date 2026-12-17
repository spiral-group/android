/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun vectors(name: String): JsonElement {
    val stream = checkNotNull(object {}.javaClass.getResourceAsStream("/vectors/$name")) { "No vectors $name" }
    return Json.parseToJsonElement(stream.use { it.reader().readText() })
}

internal val JsonElement?.text: String?
    get() = if (this == null || this is JsonNull) null else (this as JsonPrimitive).contentOrNull
