/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.aiconsent.api.AiConsentRequirement
import io.element.android.libraries.matrix.api.verification.SessionVerifiedStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class SpiralFtueRulesTest {
    private val cases = Json.parseToJsonElement(
        requireNotNull(javaClass.getResource("/spiral/ftue_rules_vectors.json")).readText()
    ).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }

    @Test
    fun `every vector gives its step`() {
        cases.forEach { case ->
            val step = case.getValue("step").let { if (it is JsonNull) null else it.jsonPrimitive.content }
            assertWithMessage(case.toString()).that(case.inputs().nextStep()?.name).isEqualTo(step)
        }
    }

    @Test
    fun `the vectors reach every row, and every row also where a later one holds`() {
        val rows = cases.map { case -> case.getValue("rows").jsonArray.map { it.jsonPrimitive.int } }
        assertThat(rows.flatMap { it.take(1) }.toSet()).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8)
        assertThat(rows.filter { it.size > 1 }.map { it.first() }.toSet()).containsExactly(0, 1, 2, 3, 4, 5, 6)
    }

    @Test
    fun `whatever else holds, an unknown or undecided verification waits and nothing is asked, but for the page one confirms on`() {
        for (consent in AiConsentRequirement.entries) {
            for (flags in 0 until 16) {
                val inputs = SpiralFtueInputs(
                    holdsForConsent = flags and 1 != 0,
                    verification = SessionVerifiedStatus.NotVerified,
                    identity = IdentityGate.Undecided,
                    hasOwnConfirmationOpen = flags and 2 != 0,
                    consent = consent,
                    asksNotifications = flags and 4 != 0,
                    asksLockScreen = flags and 8 != 0,
                )
                val expected = if (inputs.hasOwnConfirmationOpen) SpiralFtueStep.IdentityConfirmation else SpiralFtueStep.Waiting
                assertThat(inputs.nextStep()).isEqualTo(expected)
                assertThat(inputs.copy(identity = IdentityGate.Trusted).nextStep()).isEqualTo(expected)
                assertThat(inputs.copy(verification = SessionVerifiedStatus.Unknown, identity = IdentityGate.Confirmable).nextStep())
                    .isEqualTo(expected)
            }
        }
    }

    private fun JsonObject.inputs() = SpiralFtueInputs(
        holdsForConsent = get("hold")?.jsonPrimitive?.boolean ?: false,
        verification = when (val v = get("verification")?.jsonPrimitive?.content ?: "Verified") {
            "Unknown" -> SessionVerifiedStatus.Unknown
            "NotVerified" -> SessionVerifiedStatus.NotVerified
            "Verified" -> SessionVerifiedStatus.Verified
            else -> error("verification $v")
        },
        identity = IdentityGate.valueOf(get("identity")?.jsonPrimitive?.content ?: "Trusted"),
        hasOwnConfirmationOpen = get("open")?.jsonPrimitive?.boolean ?: false,
        consent = AiConsentRequirement.valueOf(get("consent")?.jsonPrimitive?.content ?: "NothingToAsk"),
        asksNotifications = get("notifications")?.jsonPrimitive?.boolean ?: false,
        asksLockScreen = get("lock")?.jsonPrimitive?.boolean ?: false,
    )
}
