/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.age

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeCheck
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeSituation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/**
 * age-gate.json, run through the SDK's own Kotlin bindings on a device and through [RustSpiralAgeRule], the app's whole way to the rule:
 * every line of the design's table (age-signal-check.md § 1), the bounds, the mark's year and revision, and a closed app.
 */
@RunWith(AndroidJUnit4::class)
class SpiralAgeGateVectorsTest {
    private val rule = RustSpiralAgeRule()

    @Test
    fun ageGateVectors() {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        val cases = Json.parseToJsonElement(bytes.decodeToString()).jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(308)
        val failures = cases.mapNotNull { case ->
            val outcome = rule.check(case.toCheck())
            val got = listOf(outcome.decision.name.snake(), outcome.keep.describe(), outcome.requestAge.toString())
            val wanted = listOf(case.string("decision"), case.record("keep").describe(), case.string("request_age"))
            if (got == wanted) null else "${case.string("id")}: got $got, wanted $wanted"
        }
        assertWithMessage("age gate").that(failures).isEmpty()
    }

    private fun JsonObject.toCheck() = SpiralAgeCheck(
        law = SpiralAgeLaw.entries.single { it.name.snake() == string("law") },
        answer = when (val answer = string("answer")) {
            "not_asked" -> SpiralAgeAnswer.NotAsked
            "shared" -> SpiralAgeAnswer.Shared(getValue("lower_bound").jsonPrimitive.intOrNull, getValue("upper_bound").jsonPrimitive.intOrNull)
            "not_shared" -> SpiralAgeAnswer.NotShared
            "verification_needed" -> SpiralAgeAnswer.VerificationNeeded
            "error" -> SpiralAgeAnswer.Error
            else -> error("no such answer: $answer")
        },
        situation = SpiralAgeSituation.entries.single { it.name.snake() == string("situation") },
        record = record("record"),
        // The vectors go up to the largest unsigned 64 and 32 bit values: the same bits
        nowMillis = string("now_ms").toULong().toLong(),
        revision = getValue("revision").jsonPrimitive.int,
        isCheckAgain = getValue("is_check_again").jsonPrimitive.boolean,
    )

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.record(key: String): SpiralAgeRecord? = (getValue(key) as? JsonObject)?.let { record ->
        val closed = record["closed"]?.jsonPrimitive?.content
        if (closed != null) {
            SpiralAgeRecord.Closed(SpiralAgeClosedReason.entries.single { it.name.snake() == closed })
        } else {
            SpiralAgeRecord.Adult(checkedOn = record.string("adult").toUInt().toInt(), revision = record.string("revision").toInt())
        }
    }

    private fun SpiralAgeRecord?.describe() = when (this) {
        null -> "nothing"
        is SpiralAgeRecord.Adult -> "adult on ${checkedOn.toUInt()} under $revision"
        is SpiralAgeRecord.Closed -> "closed: $reason"
    }

    private fun String.snake() = replace(Regex("(?<!^)([A-Z])"), "_$1").lowercase()

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/age-gate.json"

        // crates/spiral-platform/tests/vectors/age-gate.json of the SDK at spiral/main 5800b18dd, which Kotlin SDK spiral.34 was built from
        const val VECTORS_SHA256 = "6d37a9a6421a6a0d7b5d6674d9a34aa5ee13a8d04ba82a6b0ab7661b2cc69787"
    }
}
