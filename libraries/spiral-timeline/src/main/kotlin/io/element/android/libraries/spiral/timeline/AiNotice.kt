/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The server's word that an assistant's reply says it is AI (docs/DESIGNS/ai-companion-acts-2026-12-28.md): it decides when, the first
 * reply and again after three hours, and the app only draws the line.
 */
object AiNotice {
    private const val KEY = "com.spiral.ai_notice"

    /** Whether the message in [json] carries the field as exactly `true`. */
    fun isAsked(json: String?): Boolean {
        val content = json?.let(::parseJsonObject)?.get("content") as? JsonObject ?: return false
        val value = content[KEY] as? JsonPrimitive ?: return false
        return !value.isString && value.booleanOrNull == true
    }
}
