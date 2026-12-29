/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.rooms

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.spiralNameAnswers
import java.security.MessageDigest

/**
 * The `names` of call-history-search.json (1.0.5), the SDK's `crates/spiral-platform/tests/vectors`, run by iOS too: whether a name answers a
 * search, for the calls and for Contacts alike, through the SDK's Kotlin bindings, on a device. The file's other areas are the history's own
 * rules, which only the SDK's tests can run.
 */
@RunWith(AndroidJUnit4::class)
class SpiralNameAnswersVectorsTest {
    @Test
    fun rustGivesEveryNameTheAgreedAnswer() {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }).isEqualTo(VECTORS_SHA256)
        val cases = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("cases").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("area").jsonPrimitive.content == "names" }
        assertThat(cases).hasSize(34)
        val failures = cases.mapNotNull { case ->
            val got = spiralNameAnswers(
                query = case.getValue("query").jsonPrimitive.content,
                names = case.getValue("names").jsonArray.map { it.jsonPrimitive.content },
            )
            if (got == case.getValue("answers").jsonPrimitive.boolean) null else "${case["id"]} ${case["name"]}: got $got"
        }
        assertWithMessage("name answers").that(failures).isEmpty()
    }

    private companion object {
        const val VECTORS = "vectors/call-history-search.json"

        // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a, which Kotlin SDK 26.12.17-spiral.19 was built from
        const val VECTORS_SHA256 = "602d036d70edca091717ee3a21958cea51bdd611dd8b8b2510ea8bbaa5c51481"
    }
}
