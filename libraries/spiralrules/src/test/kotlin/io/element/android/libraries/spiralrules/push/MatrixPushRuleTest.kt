/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

import com.google.common.truth.Expect
import io.element.android.libraries.spiralrules.flag
import io.element.android.libraries.spiralrules.text
import io.element.android.libraries.spiralrules.vectors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test

/** The one rule for a Matrix push, over its vectors and over every combination of its inputs. */
class MatrixPushRuleTest {
    @get:Rule
    val expect: Expect = Expect.create()

    private fun JsonObject.facts(): SpiralMatrixPushFacts {
        val facts = getValue("facts").jsonObject
        return SpiralMatrixPushFacts(
            isSignedIn = facts["signedIn"].flag ?: true,
            isSigningOut = facts["signingOut"].flag ?: false,
            notificationsAllowed = facts["allowed"].flag ?: true,
            event = when (val event = facts["event"].text) {
                null, "shown" -> SpiralMatrixEvent.Shown
                "ring" -> SpiralMatrixEvent.Ring
                "notShown" -> SpiralMatrixEvent.NotShown
                "unreadable" -> SpiralMatrixEvent.Unreadable
                else -> error("unknown event $event")
            },
            roomOnScreen = facts["onScreen"].flag ?: false,
            isPinOn = facts["pin"].flag ?: false,
        )
    }

    @Test
    fun `the vectors`() {
        for (row in vectors("matrix_push_rule.json").jsonArray.map { it.jsonObject }) {
            val expected = if (row["show"].flag == true) {
                SpiralMatrixPushDecision.Show(generic = row["generic"].flag ?: false)
            } else {
                SpiralMatrixPushDecision.Drop(SpiralMatrixPushDecision.Reason.valueOf(row["drop"].text!!))
            }
            expect.withMessage("${row["facts"]}").that(SpiralMatrixPushRule.decide(row.facts())).isEqualTo(expected)
        }
    }

    private val good = SpiralMatrixPushFacts(
        isSignedIn = true,
        isSigningOut = false,
        notificationsAllowed = true,
        event = SpiralMatrixEvent.Shown,
        roomOnScreen = false,
        isPinOn = false,
    )

    // Each condition broken alone, from an event that is shown, with the reason it names
    private val broken = mapOf(
        good.copy(isSignedIn = false) to SpiralMatrixPushDecision.Reason.SignedOut,
        good.copy(isSigningOut = true) to SpiralMatrixPushDecision.Reason.SigningOut,
        good.copy(event = SpiralMatrixEvent.Unreadable) to SpiralMatrixPushDecision.Reason.Unreadable,
        good.copy(event = SpiralMatrixEvent.NotShown) to SpiralMatrixPushDecision.Reason.NotShown,
        good.copy(notificationsAllowed = false) to SpiralMatrixPushDecision.Reason.NotAllowed,
        good.copy(roomOnScreen = true) to SpiralMatrixPushDecision.Reason.OnScreen,
    )

    @Test
    fun `any one condition broken drops it, with its own reason`() {
        expect.that(SpiralMatrixPushRule.decide(good)).isEqualTo(SpiralMatrixPushDecision.Show(generic = false))
        for ((facts, reason) in broken) {
            expect.withMessage("$facts").that(SpiralMatrixPushRule.decide(facts)).isEqualTo(SpiralMatrixPushDecision.Drop(reason))
        }
    }

    @Test
    fun `the PIN changes only the words, and a ring is spared the switch and the screen but nothing else`() {
        expect.that(SpiralMatrixPushRule.decide(good.copy(isPinOn = true))).isEqualTo(SpiralMatrixPushDecision.Show(generic = true))
        for ((facts, reason) in broken) {
            // The PIN never turns a drop into a show
            expect.withMessage("pin $facts").that(SpiralMatrixPushRule.decide(facts.copy(isPinOn = true))).isEqualTo(SpiralMatrixPushDecision.Drop(reason))
        }
        val ring = good.copy(event = SpiralMatrixEvent.Ring, isPinOn = true)
        expect.that(SpiralMatrixPushRule.decide(ring.copy(notificationsAllowed = false, roomOnScreen = true)))
            .isEqualTo(SpiralMatrixPushDecision.Show(generic = false))
        val signedOut = SpiralMatrixPushDecision.Drop(SpiralMatrixPushDecision.Reason.SignedOut)
        val signingOut = SpiralMatrixPushDecision.Drop(SpiralMatrixPushDecision.Reason.SigningOut)
        expect.that(SpiralMatrixPushRule.decide(ring.copy(isSignedIn = false))).isEqualTo(signedOut)
        expect.that(SpiralMatrixPushRule.decide(ring.copy(isSigningOut = true))).isEqualTo(signingOut)
    }
}
