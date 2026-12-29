/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.rooms

import android.content.Context
import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.impl.spiral.RustSpiralRoomNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import java.util.Locale

/**
 * empty-chat-vectors.json (1.0.5), the SDK's `bindings/matrix-sdk-ffi/tests/data`, run by iOS too: which name of the SDK's says that nobody
 * else is in a chat, through the app's own way to Rust ([RustSpiralRoomNames]) and in the reader's words, on a device.
 */
@RunWith(AndroidJUnit4::class)
class SpiralEmptyChatVectorsTest {
    @Test
    fun everyCaseIsWordedInUkrainian() = everyCaseIsWorded("uk", nobodyKnown = "Порожній чат") { "$it (не в чаті)" }

    @Test
    fun everyCaseIsWordedInEnglish() = everyCaseIsWorded("en", nobodyKnown = "Empty chat") { "$it (not in chat)" }

    private fun everyCaseIsWorded(language: String, nobodyKnown: String, was: (String) -> String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bytes = instrumentation.context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }).isEqualTo(VECTORS_SHA256)
        val cases = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(15)
        val names = RustSpiralRoomNames(instrumentation.context.inLanguage(language)) { language }
        val failures = cases.mapNotNull { case ->
            fun text(key: String) = case.getValue(key).jsonPrimitive.contentOrNull
            val wanted = when (val expect = case.getValue("expect")) {
                JsonNull -> null
                is JsonPrimitive -> nobodyKnown.also { assertThat(expect.content).isEqualTo("nobody_known") }
                is JsonObject -> was(expect.getValue("was").jsonPrimitive.content)
                else -> error("no such answer")
            }
            val got = names.emptyChat(text("display_name")!!, text("raw_name"), text("canonical_alias"))
            if (got == wanted) null else "${case["name"]}: got $got, wanted $wanted"
        }
        assertWithMessage("empty chat").that(failures).isEmpty()
    }

    private fun Context.inLanguage(language: String) =
        createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })

    private companion object {
        const val VECTORS = "vectors/empty-chat-vectors.json"

        // bindings/matrix-sdk-ffi/tests/data/empty-chat-vectors.json of the SDK at d359c260a, which Kotlin SDK 26.12.17-spiral.19 was built from
        const val VECTORS_SHA256 = "02067d852e9ae25d9732bff95ca54bc012e9afd8c1b9ee102a340d23c713b2e2"
    }
}
