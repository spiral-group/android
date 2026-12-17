/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.feed

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.flag
import io.element.android.libraries.spiralrules.number
import io.element.android.libraries.spiralrules.rows
import io.element.android.libraries.spiralrules.text
import io.element.android.libraries.spiralrules.vectors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test

/** W12 § 13. */
class FeedRulesTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the time shown`() {
        val units = mapOf(
            "s" to FeedTimeUnit.Second,
            "min" to FeedTimeUnit.Minute,
            "h" to FeedTimeUnit.Hour,
            "d" to FeedTimeUnit.Day,
            "w" to FeedTimeUnit.Week,
            "mo" to FeedTimeUnit.Month,
            "y" to FeedTimeUnit.Year,
        )
        for ((age, unit, count) in cases("time", count = 30)) {
            expect.withMessage("$age").that(FeedTime.ofAge(age.number!!.toLong())).isEqualTo(FeedTime(count.number!!, units.getValue(unit.text!!)))
        }
    }

    @Test
    fun `the time shown never goes back as a post ages`() {
        val ages = (0L..200_000L) + (200_000L..70_000_000L step 10_007)
        val shown = ages.map(FeedTime::ofAge)
        shown.zipWithNext { before, after ->
            assertThat(compareValuesBy(before, after, { it.unit }, { it.count })).isAtMost(0)
        }
        assertThat(FeedTime.ofAge(Long.MAX_VALUE).unit).isEqualTo(FeedTimeUnit.Year)
        assertThat(FeedTime.ofAge(Long.MIN_VALUE)).isEqualTo(FeedTime(1, FeedTimeUnit.Second))
    }

    @Test
    fun `the length of a text`() {
        for ((text, length) in cases("length", count = 16)) {
            expect.withMessage("$text").that(FeedText.length(text.text!!)).isEqualTo(length.number)
        }
    }

    @Test
    fun `the counter of a text`() {
        val kinds = mapOf("post" to FeedTextKind.Post, "comment" to FeedTextKind.Comment, "detail" to FeedTextKind.ReportDetail)
        for (case in cases("counter", count = 11)) {
            val (kindName, length, isPostable, shown) = case
            val kind = kinds.getValue(kindName.text!!)
            val counter = when (val value = kind.counter(length.number!!)) {
                is FeedTextCounter.Left -> listOf("left", value.count)
                is FeedTextCounter.Over -> listOf("over", value.count)
                null -> null
            }
            expect.withMessage("$case").that(kind.isPostable(length.number!!)).isEqualTo(isPostable.flag)
            expect.withMessage("$case").that(counter).isEqualTo(wordAndNumber(shown))
        }
    }

    @Test
    fun `a report needs no words`() {
        assertThat(FeedTextKind.ReportDetail.isPostable(0)).isTrue()
    }

    @Test
    fun `badges and the pill`() {
        for ((unread, badge) in cases("badge", count = 5)) {
            expect.withMessage("$unread").that(FeedCounts.badge(unread.number!!)).isEqualTo(badge.text)
        }
        for ((count, pill) in cases("pill", count = 5)) {
            val shown = when (val value = FeedCounts.newPosts(count.number!!)) {
                is FeedCounts.NewPosts.Count -> listOf("plural", value.count)
                FeedCounts.NewPosts.Many -> "many"
                null -> null
            }
            expect.withMessage("$count").that(shown).isEqualTo(if (pill is JsonArray) wordAndNumber(pill) else pill.text)
        }
    }

    @Test
    fun `the times to wait`() {
        for ((seconds, minutes) in cases("waitMinutes", count = 5)) {
            expect.withMessage("$seconds").that(FeedCounts.waitMinutes(seconds.number!!)).isEqualTo(minutes.number)
        }
        for ((seconds, hours) in cases("waitHours", count = 6)) {
            expect.withMessage("$seconds").that(FeedCounts.waitHours(seconds.number)).isEqualTo(hours.number)
        }
        assertThat(FeedCounts.waitMinutes(Int.MAX_VALUE)).isEqualTo(35_791_395)
        assertThat(FeedCounts.waitMinutes(Int.MIN_VALUE)).isEqualTo(1)
        assertThat(FeedCounts.waitHours(Int.MAX_VALUE)).isEqualTo(596_524)
        for ((seconds, isDailyCap) in cases("dailyCap", count = 2)) {
            expect.withMessage("$seconds").that(FeedCounts.isDailyCap(seconds.number!!)).isEqualTo(isDailyCap.flag)
        }
    }

    @Test
    fun `an author's name`() {
        for (case in cases("name", count = 5)) {
            val (id, name, isWithheld, shown) = case
            val expected = shown.text.takeUnless { it == "<screen_feed_author_withheld_name>" }
            expect.withMessage("$case").that(FeedAuthorName.of(id.text!!, name.text, isWithheld.flag!!)).isEqualTo(expected)
        }
    }

    private fun cases(name: String, count: Int): List<JsonArray> {
        val value = vectors("feed.json").jsonObject.getValue(name)
        return ((value as? JsonObject)?.getValue("cases") ?: value).rows.also { assertThat(it).hasSize(count) }
    }

    private fun wordAndNumber(json: JsonElement): List<Any?>? = when (json) {
        is JsonNull -> null
        is JsonPrimitive -> error("Not a pair: $json")
        else -> json.jsonArray.let { listOf(it[0].text, it[1].number) }
    }
}
