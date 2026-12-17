/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.spiralRoomListMoveLine
import java.security.MessageDigest

/**
 * room-list-line-vectors.json (Q1), run through the SDK's own Kotlin bindings on a device: the room list's line of a move, as
 * `Room.spiralLatestMoveLine` picks it, through the pure `spiralRoomListMoveLine` it reads the latest event with. The app passes its push
 * language (`SpiralLanguage`), as the cases' `language` does, and draws the line as it comes.
 */
@RunWith(AndroidJUnit4::class)
class SpiralRoomListLineVectorsTest {
    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    @Test
    fun roomListLineVectors() {
        val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(58)
        val failures = cases.mapNotNull { case ->
            val line = spiralRoomListMoveLine(raw(case.getValue("event")), case.getValue("language").jsonPrimitive.content)
            val wanted = case.getValue("expect").let { if (it is JsonNull) null else it.jsonPrimitive.content }
            if (line == wanted) null else "${case["name"]}: got $line, wanted $wanted"
        }
        assertWithMessage("room list line").that(failures).isEmpty()
    }

    // An event is an object, or a string taken as it is
    private fun raw(event: JsonElement): String = (event as? JsonPrimitive)?.takeIf { it.isString }?.content ?: event.toString()

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/room-list-line-vectors.json"

        // crates/spiral-app-state/tests/data/SHA256 of the SDK at spiral/main 5800b18dd, which Kotlin SDK spiral.34 was built from
        const val VECTORS_SHA256 = "d064724dff0cceeeeda933ad7994d22aafdf50639df0eb40fa424fcd2f955573"
    }
}
