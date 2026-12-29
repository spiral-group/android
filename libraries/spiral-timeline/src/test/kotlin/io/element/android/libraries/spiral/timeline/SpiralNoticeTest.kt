/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import java.time.Instant

class SpiralNoticeTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the notices of W3`() {
        for (vector in objectVectors("notices", count = 21)) {
            val facts = vector.getValue("facts").jsonObject
            val data = data(facts)
            val notice = SpiralNotice.parse(data)
            val summary = CallSummary.parse(data)
            expect.withMessage("$facts").that(if (summary != null) "call_summary" else notice?.wireName()).isEqualTo(vector.textOrNull("is"))
            for (key in vector.keys - setOf("facts", "is", "note")) {
                expect.withMessage("$facts $key").that(value(key, notice, summary)).isEqualTo(vector.textOrNull(key))
            }
        }
    }

    private fun value(key: String, notice: SpiralNotice?, summary: CallSummary?): String? = when (key) {
        "subtitle" -> (notice as SpiralNotice.ReferralJoined).let { it.joinedDisplayName ?: it.joinedUserId }
        "firstName" -> (notice as SpiralNotice.Welcome).ownerFirstName
        "personal" -> (notice as SpiralNotice.Welcome).isPersonalAssistant.toString()
        "until" -> (notice as SpiralNotice.AiCategoryPaused).pauseUntil?.toString()
        "category" -> (notice as SpiralNotice.AiCategoryPaused).category.wireName
        "title" -> checkNotNull(summary).title ?: "notice_summary_moved_title"
        "long" -> checkNotNull(summary).isLong.toString()
        else -> error("Nothing to compare $key with")
    }

    @Test
    fun `every kind without one of its variables, with a blank one and with one of another type`() {
        for ((kind, variables) in VARIABLES) {
            val all = facts(kind, variables.associate { it.key to it.value })
            expect.withMessage(kind).that(SpiralNotice.parse(data(all))?.wireName()).isEqualTo(kind)
            for (variable in variables) {
                val others = all - variable.key
                val name = "$kind ${variable.key}"
                expect.withMessage("$name missing").that(SpiralNotice.parse(data(others)) != null).isEqualTo(variable.isOptional)
                val numeric = JsonObject(others + (variable.key to JsonPrimitive(5)))
                expect.withMessage("$name a number").that(SpiralNotice.parse(data(numeric)) != null).isEqualTo(variable.isOptional && !variable.isDate)
                val empty = JsonObject(others + (variable.key to JsonPrimitive("")))
                expect.withMessage("$name empty").that(SpiralNotice.parse(data(empty)) != null)
                    .isEqualTo(variable.isOptional && !variable.isDate || variable.mayBeEmpty)
                val blank = JsonObject(others + (variable.key to JsonPrimitive(" \n")))
                expect.withMessage("$name blank").that(SpiralNotice.parse(data(blank)) != null)
                    .isEqualTo(variable.isOptional && !variable.isDate || variable.mayBeEmpty || variable.mayBeBlank)
            }
        }
        assertThat(VARIABLES).hasSize(17)
    }

    @Test
    fun `ids aren't trimmed and texts are`() {
        val relayed = facts("relayed_to_owner", mapOf("note" to " a note\n", "from_user_id" to "@b:x ", "room_id" to "!r:x"))
        assertThat(SpiralNotice.parse(data(relayed))).isEqualTo(SpiralNotice.RelayedToOwner("a note", "@b:x ", "!r:x"))
        val padded = facts("summary_moved_to_dm", mapOf("room_id" to " !r:x"))
        assertThat(SpiralNotice.parse(data(padded))).isNull()
    }

    @Test
    fun `a relayed note's name is one line, and anything else is no name`() {
        val names = mapOf(""""Olena\n K"""" to "Olena K", "null" to null, "5" to null, "{}" to null, "\" \"" to null, """"\u200B"""" to null)
        for ((name, expected) in names) {
            val data = """{"com.spiral.notice":{"kind":"relayed_to_owner","note":"N","from_user_id":"@a:x","room_id":"!r:x","from_display_name":$name}}"""
            expect.withMessage(name).that(SpiralNotice.parse(data)).isEqualTo(SpiralNotice.RelayedToOwner("N", "@a:x", "!r:x", expected))
        }
    }

    @Test
    fun `a linked Apple account names no device`() {
        assertThat(SpiralNotice.parse(data(facts("apple_linked", mapOf("device_name" to "iPhone"))))).isEqualTo(SpiralNotice.AppleLinked)
    }

    @Test
    fun `a linked Google account names no device`() {
        assertThat(SpiralNotice.parse(data(facts("google_linked", mapOf("device_name" to "Pixel 9"))))).isEqualTo(SpiralNotice.GoogleLinked)
        assertThat(SpiralNotice.parse(data(facts("google_linked", emptyMap())))).isEqualTo(SpiralNotice.GoogleLinked)
    }

    @Test
    fun `a number that moved to another account names no number and nobody`() {
        assertThat(SpiralNotice.parse(data(facts("phone_number_moved", emptyMap())))).isEqualTo(SpiralNotice.PhoneNumberMoved)
        assertThat(SpiralNotice.parse(data(facts("phone_number_moved", mapOf("user_id" to "@a:x"))))).isEqualTo(SpiralNotice.PhoneNumberMoved)
    }

    @Test
    fun `a time with a zone, an offset or a fraction`() {
        val expected = SpiralNotice.AiBudgetReached(Instant.parse("2026-10-11T00:00:00Z"))
        for (time in listOf("2026-10-11T00:00:00Z", "2026-10-11T03:00:00+03:00", "2026-10-11T00:00:00.000Z", "2026-10-10T21:30:00.000-02:30")) {
            expect.withMessage(time).that(SpiralNotice.parse(data(facts("ai_budget_reached", mapOf("resets_at" to time))))).isEqualTo(expected)
        }
        for (time in listOf("2026-10-11", "2026-10-11T00:00:00", "", "0")) {
            expect.withMessage(time).that(SpiralNotice.parse(data(facts("ai_budget_reached", mapOf("resets_at" to time))))).isNull()
        }
    }

    @Test
    fun `a first name`() {
        for ((name, first) in mapOf("Alice Smith" to "Alice", " Анна  Б" to "Анна", "Alice\u00A0Smith" to "Alice", "Cher" to "Cher", " " to "")) {
            expect.withMessage(name).that(SpiralNotice.Welcome(name, "A", behavior = null).ownerFirstName).isEqualTo(first)
        }
    }

    @Test
    fun `what isn't a notice`() {
        val facts = listOf("\"welcome\"", "{}", "{\"kind\":1}")
        for (data in listOf("", "{", "[]", "null", "{}") + facts.map { """{"com.spiral.notice":$it}""" }) {
            expect.withMessage(data).that(SpiralNotice.parse(data)).isNull()
            expect.withMessage(data).that(CallSummary.parse(data)).isNull()
        }
    }

    private data class Variable(
        val key: String,
        val value: String,
        val isOptional: Boolean = false,
        val isDate: Boolean = false,
        val mayBeBlank: Boolean = false,
        val mayBeEmpty: Boolean = false,
    )

    private companion object {
        val VARIABLES: Map<String, List<Variable>> = mapOf(
            "referral_joined" to listOf(Variable("joined_user_id", "@a:x"), Variable("joined_display_name", "A", isOptional = true)),
            "welcome" to listOf(
                Variable("owner_display_name", "O", mayBeBlank = true),
                Variable("agent_display_name", "A", mayBeBlank = true),
                Variable("behavior", "b", isOptional = true),
            ),
            "phrase_changed" to listOf(Variable("device_name", "D", isOptional = true)),
            "apple_linked" to emptyList(),
            "google_linked" to emptyList(),
            "phone_number_moved" to emptyList(),
            "reply_failed" to emptyList(),
            "action_done_reply_failed" to emptyList(),
            "reply_withheld" to emptyList(),
            "ai_budget_reached" to listOf(Variable("resets_at", "2026-10-11T00:00:00Z", isDate = true)),
            "ai_category_paused" to listOf(
                Variable("category", "calls", mayBeEmpty = true),
                Variable("pause_until", "2026-10-11T00:00:00Z", isOptional = true, isDate = true),
            ),
            "message_passed_to_owner" to listOf(Variable("owner_display_name", "O"), Variable("greeting", "G", isOptional = true)),
            "intro_suggestion" to listOf(Variable("candidate_agent_mxid", "@a:x"), Variable("summary", "S"), Variable("suggested_opener", "O")),
            "summary_moved_to_dm" to listOf(Variable("room_id", "!r:x")),
            "recording_moved_to_dm" to listOf(Variable("room_id", "!r:x")),
            "relayed_to_owner" to listOf(
                Variable("note", "N"),
                Variable("from_user_id", "@a:x"),
                Variable("room_id", "!r:x"),
                Variable("from_display_name", "A", isOptional = true),
            ),
            "ai_consent_needed" to listOf(Variable("agent_display_name", "A")),
        )
    }
}

private fun data(facts: JsonObject): String = buildJsonObject { put("com.spiral.notice", facts) }.toString()

private fun facts(kind: String, variables: Map<String, String>): JsonObject =
    JsonObject((variables + ("kind" to kind)).mapValues { JsonPrimitive(it.value) })

private operator fun JsonObject.minus(key: String): JsonObject = JsonObject(toMap() - key)

private fun SpiralNotice.wireName(): String = when (this) {
    is SpiralNotice.ReferralJoined -> "referral_joined"
    is SpiralNotice.Welcome -> "welcome"
    is SpiralNotice.PhraseChanged -> "phrase_changed"
    SpiralNotice.AppleLinked -> "apple_linked"
    SpiralNotice.GoogleLinked -> "google_linked"
    SpiralNotice.PhoneNumberMoved -> "phone_number_moved"
    SpiralNotice.ReplyFailed -> "reply_failed"
    SpiralNotice.ActionDoneReplyFailed -> "action_done_reply_failed"
    SpiralNotice.ReplyWithheld -> "reply_withheld"
    is SpiralNotice.AiBudgetReached -> "ai_budget_reached"
    is SpiralNotice.AiCategoryPaused -> "ai_category_paused"
    is SpiralNotice.MessagePassedToOwner -> "message_passed_to_owner"
    is SpiralNotice.IntroSuggestion -> "intro_suggestion"
    is SpiralNotice.SummaryMovedToDm -> "summary_moved_to_dm"
    is SpiralNotice.RecordingMovedToDm -> "recording_moved_to_dm"
    is SpiralNotice.RelayedToOwner -> "relayed_to_owner"
    is SpiralNotice.AiConsentNeeded -> "ai_consent_needed"
}
