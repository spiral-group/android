/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

/**
 * W12 § 13's golden vectors, byte for byte the JSON block of `~/Projects/docs/DESIGNS/android/W12-feed.md` (the lines between its
 * ```` ```json ```` and the closing fence). A copy: its hash says whether it still is the block it was copied from, so an edit of either
 * side shows. Recompute with `shasum -a 256` over those lines when the spec changes, and run every block again.
 */
object FeedVectors {
    const val SHA_256 = "5dd2da47d02a6784c5bea68cf87b0434f5ba64c38598a7219eda4aafa4140cab"

    private val all: JsonObject by lazy {
        val stream = checkNotNull(javaClass.getResourceAsStream("/vectors/w12-feed.json")) { "No vectors" }
        val bytes = stream.use { it.readBytes() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(hash == SHA_256) { "w12-feed.json is not the copied block: $hash" }
        Json.parseToJsonElement(bytes.decodeToString()) as JsonObject
    }

    /** One block of § 13 by its name, as `errors` or `readOn`. */
    fun block(name: String): JsonElement = checkNotNull(all[name]) { "No block $name" }
}
