/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test

class CallSummaryTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `all of it`() {
        val summary = parse(
            """"summary":" We met ","title":"Monday","decisions_title":"Decided","decisions":["a"," ","b "],"action_items_title":"","action_items":["c"]"""
        )
        assertThat(summary).isEqualTo(
            CallSummary(
                text = "We met",
                title = "Monday",
                decisionsTitle = "Decided",
                decisions = listOf("a", "b"),
                actionItemsTitle = null,
                actionItems = listOf("c"),
            )
        )
    }

    @Test
    fun `what is missing or of another type`() {
        for (
            facts in listOf(
                """"decisions":[],"action_items":[]""",
                """"summary":" ","decisions":[],"action_items":[]""",
                """"summary":1,"decisions":[],"action_items":[]""",
                """"summary":"S","action_items":[]""",
                """"summary":"S","decisions":[]""",
                """"summary":"S","decisions":[1],"action_items":[]""",
                """"summary":"S","decisions":["a"],"action_items":["b",null]""",
                """"summary":"S","decisions":{},"action_items":[]""",
            )
        ) {
            expect.withMessage(facts).that(parse(facts)).isNull()
        }
    }

    @Test
    fun `long from the 301st character and the fourth item`() {
        fun isLong(text: String = "S", decisions: List<String> = emptyList(), actionItems: List<String> = emptyList()) =
            CallSummary(text, null, null, decisions, null, actionItems).isLong
        assertThat(isLong(text = "x".repeat(300))).isFalse()
        assertThat(isLong(text = "x".repeat(301))).isTrue()
        assertThat(isLong(decisions = List(3) { "a" }, actionItems = List(3) { "b" })).isFalse()
        assertThat(isLong(decisions = List(4) { "a" })).isTrue()
        assertThat(isLong(actionItems = List(4) { "a" })).isTrue()
        assertThat(isLong(decisions = List(2) { "x".repeat(100) }, actionItems = listOf("x".repeat(100)))).isFalse()
        assertThat(isLong(decisions = List(2) { "x".repeat(100) }, actionItems = listOf("x".repeat(101)))).isTrue()
    }

    @Test
    fun `characters as the reader counts them`() {
        for (character in listOf("👍", "👨‍👩‍👧", "🇺🇦", "é", "е\u0301")) {
            expect.withMessage(character).that(CallSummary(character.repeat(300), null, null, emptyList(), null, emptyList()).isLong).isFalse()
            expect.withMessage(character).that(CallSummary(character.repeat(301), null, null, emptyList(), null, emptyList()).isLong).isTrue()
        }
    }

    private fun parse(facts: String) = CallSummary.parse("""{"com.spiral.notice":{"kind":"call_summary",$facts}}""")
}
