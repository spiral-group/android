/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.flag
import io.element.android.libraries.spiralrules.text
import io.element.android.libraries.spiralrules.vectors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/** The one rule for showing a direct push, over every row of W1 § 16 A and A13 § 12 A, in each state of its account. */
class PushShowRuleTest {
    @get:Rule
    val expect: Expect = Expect.create()

    private val signedIn = SpiralPushFacts(
        sessionId = "@bob:spiral.md",
        isSignedIn = true,
        isSigningOut = false,
        notificationsAllowed = true,
        isPinOn = false,
        onScreen = null,
        canAskUnlock = true,
    )

    private val rows: List<JsonObject> = vectors("push_payloads.json").jsonArray.map { it.jsonObject }

    private fun JsonObject.data(withSecret: Boolean = true): Map<String, String?> {
        val data = getValue("data").jsonObject.mapValues { it.value.text }
        // "cs is valid and omitted" in the vectors
        return if (withSecret && "cs" !in data) data + ("cs" to "s") else data
    }

    // A13 § 12's rows say "subject" where W1's give the words
    private fun JsonObject.isShown() = "key" in this || this["parse"].text == "subject"

    private fun decide(data: Map<String, String?>, facts: SpiralPushFacts?) = SpiralPushShowRule.decide(SpiralPushPayload.parse(data), facts)

    @Test
    fun `a signed-in account with nothing on screen is shown what the vectors show`() {
        for (row in rows) {
            val decision = decide(row.data(), signedIn)
            val shown = row.isShown()
            expect.withMessage("shown ${row.data()}").that(decision is SpiralPushDecision.Show).isEqualTo(shown)
            when {
                shown -> {
                    decision as SpiralPushDecision.Show
                    expect.withMessage("account ${row.data()}").that(decision.sessionId).isEqualTo("@bob:spiral.md")
                    expect.withMessage("actions ${row.data()}").that(decision.withActions).isEqualTo(row["actions"].flag ?: false)
                    expect.withMessage("named from ${row.data()}").that(decision.nameFrom).isEqualTo(row["entry"].text)
                    row["channel"].text?.let { expect.withMessage("channel ${row.data()}").that(decision.content.channel.name.lowercase()).isEqualTo(it) }
                }
                row["claimed"].flag == false -> expect.withMessage("${row.data()}").that(decision)
                    .isEqualTo(SpiralPushDecision.Drop(SpiralPushDecision.Reason.NotOurs))
                row["parse"].text == "badge" -> expect.withMessage("${row.data()}").that(decision)
                    .isEqualTo(SpiralPushDecision.Drop(SpiralPushDecision.Reason.BadgeOnly))
                row["shown"].flag == false || row["parse"].text == "invalid" ->
                    expect.withMessage("${row.data()}").that(decision).isInstanceOf(SpiralPushDecision.Count::class.java)
            }
        }
    }

    @Test
    fun `nothing is shown for a secret no signed-in account holds, nor while it signs out or may not show anything`() {
        val dropped = listOf(
            null to SpiralPushDecision.Reason.UnknownSecret,
            // The secret is still known, the session isn't: a row orphaned after a slow removal, or a sign-out that has finished
            signedIn.copy(isSignedIn = false) to SpiralPushDecision.Reason.SignedOut,
            signedIn.copy(isSigningOut = true) to SpiralPushDecision.Reason.SigningOut,
            signedIn.copy(notificationsAllowed = false) to SpiralPushDecision.Reason.NotAllowed,
        )
        for (row in rows.filter { it.isShown() }) {
            expect.withMessage("no secret ${row.data()}").that(decide(row.data(withSecret = false), signedIn))
                .isEqualTo(SpiralPushDecision.Drop(SpiralPushDecision.Reason.NoSecret))
            for ((facts, reason) in dropped) {
                expect.withMessage("$reason ${row.data()}").that(decide(row.data(), facts)).isEqualTo(SpiralPushDecision.Drop(reason))
            }
        }
    }

    @Test
    fun `with the app PIN on every kind is shown with generic words and no buttons`() {
        for (row in rows.filter { it.isShown() }) {
            val decision = decide(row.data(), signedIn.copy(isPinOn = true)) as SpiralPushDecision.Show
            expect.withMessage("named ${row.data()}").that(decision.nameFrom).isNull()
            expect.withMessage("actions ${row.data()}").that(decision.withActions).isFalse()
        }
    }

    @Test
    fun `what is on screen for the account isn't shown, anything else is`() {
        for (row in rows.filter { it.isShown() }) {
            val route = SpiralPushContent.of(SpiralPushPayload.parse(row.data()) as SpiralPushPayload.Subject).route
            if (route != null) {
                expect.withMessage("on screen ${row.data()}").that(decide(row.data(), signedIn.copy(onScreen = route)))
                    .isEqualTo(SpiralPushDecision.Drop(SpiralPushDecision.Reason.OnScreen))
            }
            for (other in listOf(SpiralPushRoute.Approval("other"), SpiralPushRoute.Post("other"))) {
                expect.withMessage("$other open ${row.data()}").that(decide(row.data(), signedIn.copy(onScreen = other)))
                    .isInstanceOf(SpiralPushDecision.Show::class.java)
            }
        }
    }

    @Test
    fun `the notices list hides a notice, an open post its like, comment and reply, not an approval of the same id`() {
        fun shown(data: Map<String, String?>, onScreen: SpiralPushRoute) =
            decide(data + ("cs" to "s"), signedIn.copy(onScreen = onScreen)) is SpiralPushDecision.Show
        assertThat(shown(mapOf("spiral_kind" to "feed_notice", "spiral_id" to "n1"), SpiralPushRoute.Notices)).isFalse()
        assertThat(shown(mapOf("spiral_kind" to "feed_like", "spiral_id" to "P1", "spiral_group" to "2026-10-30"), SpiralPushRoute.Post("p1"))).isFalse()
        assertThat(shown(mapOf("spiral_kind" to "feed_comment", "spiral_id" to "c1", "spiral_post" to "p1"), SpiralPushRoute.Post("p1"))).isFalse()
        assertThat(shown(mapOf("spiral_kind" to "feed_reply", "spiral_id" to "c2", "spiral_post" to "p1"), SpiralPushRoute.Post("p2"))).isTrue()
        assertThat(shown(mapOf("spiral_kind" to "approval", "spiral_id" to "p1"), SpiralPushRoute.Post("p1"))).isTrue()
        // The app's ids are lowercased (ApprovalId); the platform's may not be
        assertThat(shown(mapOf("spiral_kind" to "approval", "spiral_id" to "A1"), SpiralPushRoute.Approval("a1"))).isFalse()
        // An update has no route, so nothing on screen can be what it is about
        assertThat(shown(mapOf("spiral_kind" to "future-kind", "spiral_id" to "x"), SpiralPushRoute.Notices)).isTrue()
    }

    @Test
    fun `a push about verifying an agent is dropped, never worded as an update that would bring it`() {
        val data = mapOf("spiral_kind" to "verification", "spiral_id" to "v1", "cs" to "s")
        for (facts in listOf(signedIn, signedIn.copy(isPinOn = true), signedIn.copy(notificationsAllowed = false), null)) {
            assertThat(decide(data, facts)).isEqualTo(SpiralPushDecision.Drop(SpiralPushDecision.Reason.Withdrawn))
        }
    }

    @Test
    fun `buttons need a phone that can ask for its unlock`() {
        val data = mapOf("spiral_kind" to "approval", "spiral_id" to "a1", "cs" to "s")
        assertThat((decide(data, signedIn.copy(canAskUnlock = false)) as SpiralPushDecision.Show).withActions).isFalse()
        assertThat((decide(data, signedIn) as SpiralPushDecision.Show).withActions).isTrue()
    }

    @Test
    fun `buttons only on a push younger than a reply card, or one whose age isn't known`() {
        val data = mapOf("spiral_kind" to "approval", "spiral_id" to "a1", "cs" to "s")
        fun withActions(age: Duration?) = (decide(data, signedIn.copy(pushAge = age)) as SpiralPushDecision.Show).withActions
        assertThat(withActions(null)).isTrue()
        assertThat(withActions(24.hours)).isTrue()
        assertThat(withActions(24.hours + 1.milliseconds)).isFalse()
    }

    @Test
    fun `a decision's text holds the kind only`() {
        val data = mapOf("spiral_kind" to "approval", "spiral_id" to "secret-id", "cs" to "secret-cs")
        assertThat(decide(data, signedIn).toString()).isEqualTo("Show(approval)")
    }
}
