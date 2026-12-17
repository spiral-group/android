/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.rules

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.model.FeedActivityKind
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticeStatement
import io.element.android.libraries.feed.api.model.FeedNoticeTrigger
import io.element.android.libraries.feed.api.model.FeedReportOutcome
import io.element.android.libraries.feed.api.rules.FeedActivityWords.Context
import io.element.android.libraries.feed.api.rules.FeedActivityWords.Title
import io.element.android.libraries.feed.api.rules.FeedNoticeContent.Line
import io.element.android.libraries.feed.test.FeedVectors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import org.junit.Test
import kotlin.time.Instant

class FeedRulesTest {
    @Test
    fun `whether the server's rules are newer than the app's`() {
        val block = FeedVectors.block("rulesOutdated") as JsonObject
        assertThat(block.getValue("app").text).isEqualTo(FeedRules.VERSION)
        val cases = (block.getValue("cases") as JsonArray).map { it as JsonArray }
        assertThat(cases).hasSize(4)
        cases.forEach { (server, outdated) ->
            assertThat(FeedRules.isOutdated(server.text)).isEqualTo((outdated as JsonPrimitive).boolean)
        }
    }

    @Test
    fun `the activity entry a push names`() {
        val cases = (FeedVectors.block("pushEntryId") as JsonArray).map { it as JsonArray }
        assertThat(cases).hasSize(5)
        cases.forEach { (kind, id, group, expected) ->
            assertThat(FeedPushEntryId.of(kind.text!!, id.text!!, group.text)).isEqualTo(expected.text)
        }
    }

    @Test
    fun `the words of an activity entry`() {
        val cases = (FeedVectors.block("activityWords") as JsonArray).map { it as JsonObject }
        assertThat(cases).hasSize(5)
        cases.forEach { case ->
            val kind = FeedActivityKind.from(case.getValue("kind").text!!)
            if (case["skipped"]?.let { (it as JsonPrimitive).boolean } == true) {
                assertThat(kind).isNull()
                return@forEach
            }
            val words = FeedActivityWords.of(
                kind = kind!!,
                name = case.getValue("name").text!!,
                total = case["total"]?.let { (it as JsonPrimitive).int } ?: 1,
                preview = case["preview"]?.text,
            )
            when (val key = case["key"]?.text) {
                null -> assertThat(words.title).isEqualTo(Title.Name(case.getValue("text").text!!))
                else -> assertThat(words.title.vectorForm()).isEqualTo(key to (case.getValue("args") as JsonArray).map(::argument))
            }
            val context = when (words.context) {
                Context.Comment -> "comment_context"
                Context.Reply -> "reply_context"
                null -> null
            }
            assertThat(context).isEqualTo(case["context"]?.text)
        }
    }

    @Test
    fun `the statement of a notice, no line dropped or merged`() {
        val cases = (FeedVectors.block("statement") as JsonArray).map { it as JsonObject }
        assertThat(cases).hasSize(8)
        cases.forEach { case ->
            val content = FeedNoticeContent.of(notice(case))
            assertThat(content.reasons.map(::lineName)).isEqualTo((case.getValue("reasons") as JsonArray).map { it.text })
            case["summary"]?.let { summary ->
                assertThat(content.summary.map(::lineName)).isEqualTo((summary as JsonArray).map { it.text })
            }
            case["title"]?.let { assertThat(content.title.name.lowercase()).isEqualTo(it.text) }
        }
    }

    @Test
    fun `the author's notice keeps every element of the statement, in order`() {
        val until = Instant.parse("2026-12-01T00:00:00Z")
        val content = FeedNoticeContent.of(
            notice(
                kind = FeedNoticeKind.Suspended,
                statement = aStatement(trigger = FeedNoticeTrigger.Reports, until = until).copy(
                    ruleTitle = " Hate ",
                    ruleExplanation = "  ",
                    moderatorComment = "Twice.",
                    legalGround = "Terms § 6",
                    appealContact = "appeal@spiral.md",
                ),
            )
        )
        assertThat(content.title).isEqualTo(FeedNoticeContent.Title.Suspended)
        assertThat(content.summary).containsExactly(Line.Until(until))
        assertThat(content.reasons).containsExactly(
            Line.TriggerReports,
            Line.ByModerator,
            Line.Rule("Hate", explanation = null),
            Line.ModeratorComment("Twice."),
            Line.LegalGround("Terms § 6"),
            Line.Appeal("appeal@spiral.md"),
        ).inOrder()
    }

    private fun notice(case: JsonObject): FeedNotice {
        val kind = FeedNoticeKind.from(case.getValue("kind").text!!)
        return notice(
            kind = kind,
            statement = aStatement(
                trigger = case["trigger"]?.text?.let(FeedNoticeTrigger::from),
                isAutomated = case["automated"]?.let { (it as JsonPrimitive).boolean } ?: false,
                isDetected = case["detected"]?.let { (it as JsonPrimitive).boolean } ?: false,
                tier = case["tier"]?.let { (it as JsonPrimitive).int },
                outcome = case["outcome"]?.text?.let(FeedReportOutcome::from),
                ruleTitle = case["rule_title"]?.text,
            ),
        )
    }

    private fun notice(kind: FeedNoticeKind, statement: FeedNoticeStatement) = FeedNotice(
        id = "n",
        kind = kind,
        createdAt = Instant.parse("2026-11-25T10:00:00Z"),
        isRead = false,
        postId = "p",
        commentId = null,
        reportId = null,
        statement = statement,
    )

    private fun aStatement(
        trigger: FeedNoticeTrigger? = null,
        isAutomated: Boolean = false,
        isDetected: Boolean = false,
        tier: Int? = null,
        outcome: FeedReportOutcome? = null,
        ruleTitle: String? = null,
        until: Instant? = null,
    ) = FeedNoticeStatement(
        restriction = null,
        until = until,
        tier = tier,
        trigger = trigger,
        isAutomated = isAutomated,
        isDetectedByAutomatedMeans = isDetected,
        rule = null,
        ruleTitle = ruleTitle,
        ruleExplanation = null,
        moderatorComment = null,
        legalGround = null,
        appealContact = null,
        targetKind = null,
        deadline = null,
        outcome = outcome,
    )

    private fun lineName(line: Line): String = when (line) {
        Line.TriggerReport -> "trigger_report"
        Line.TriggerReports -> "trigger_reports"
        Line.TriggerFilter -> "trigger_filter"
        Line.TriggerModerator -> "trigger_moderator"
        Line.TriggerSla -> "trigger_sla"
        Line.ByModerator -> "by_moderator"
        Line.AutomatedDetected -> "automated_detected"
        Line.DecidedAutomatically -> "decided_automatically"
        Line.ModeratorDecided -> "moderator_decided"
        Line.Automated -> "automated"
        is Line.Rule -> "rule"
        Line.TierNew -> "tier_new"
        Line.TierStandard -> "tier_standard"
        Line.OutcomeNoAction -> "outcome_no_action"
        Line.OutcomeActionTaken -> "outcome_action_taken"
        Line.OutcomeTargetDeleted -> "outcome_target_deleted"
        else -> line.toString()
    }

    private fun Title.vectorForm(): Pair<String, List<Any?>> = when (this) {
        is Title.LikedOne -> "liked_one" to listOf(name)
        is Title.LikedMany -> "liked_many" to listOf(name, listOf("others", others))
        is Title.Quote -> "quote" to listOf(name, text)
        is Title.Name -> "name" to listOf(name)
    }

    private fun argument(element: JsonElement): Any? = when (element) {
        is JsonArray -> listOf(element[0].text, (element[1] as JsonPrimitive).int)
        else -> element.text
    }

    private val JsonElement.text: String? get() = if (this is JsonNull) null else (this as JsonPrimitive).content
}
