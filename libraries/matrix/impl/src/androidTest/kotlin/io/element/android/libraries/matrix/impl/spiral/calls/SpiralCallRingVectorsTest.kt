/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/**
 * call-ring.json (1.0.5), the SDK's `crates/spiral-platform/tests/vectors`, run by iOS too: whether starting a call rings the room or
 * joins the call already there, through the app's own way to Rust (`RustSpiralCallRules`) and the SDK's Kotlin bindings, on a device.
 */
@RunWith(AndroidJUnit4::class)
class SpiralCallRingVectorsTest {
    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    @Test
    fun rustGivesEveryCaseTheAgreedAnswer() {
        val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(12)
        val rules = RustSpiralCallRules()
        val failures = cases.mapNotNull { case ->
            val rings = rules.startRings(
                isAnswer = case.getValue("is_answer").jsonPrimitive.boolean,
                participants = case.getValue("participants").takeUnless { it is JsonNull }?.jsonArray?.map { UserId(it.jsonPrimitive.content) },
                ownUserId = UserId(case.getValue("me").jsonPrimitive.content),
            )
            val wanted = case.getValue("rings").jsonPrimitive.boolean
            if (rings == wanted) null else "${case["id"]} ${case["from"]}: got $rings, wanted $wanted"
        }
        assertWithMessage("call ring").that(failures).isEmpty()
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/call-ring.json"

        // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a, which Kotlin SDK 26.12.17-spiral.19 was built from
        const val VECTORS_SHA256 = "9c48df47d0162be5c9e27df3225c04993b585c4b2d253a7531ecc7b8a8e167cf"
    }
}
