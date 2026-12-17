/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** A call's summary (W3 § 10.4). It comes as a notice does, but is what the agent said, in its words and language, so it stays a message. */
data class CallSummary(
    val text: String,
    /** Null on one stored without titles; then the app words it, and the lists go without theirs. */
    val title: String?,
    val decisionsTitle: String?,
    val decisions: List<String>,
    val actionItemsTitle: String?,
    val actionItems: List<String>,
) {
    /** Worked out once and not in the row, which measures nothing as it scrolls. */
    val isLong: Boolean = characterCount(text) > MAX_FOLDED_CHARACTERS ||
        decisions.size > MAX_FOLDED_ITEMS ||
        actionItems.size > MAX_FOLDED_ITEMS ||
        (decisions + actionItems).sumOf(::characterCount) > MAX_FOLDED_CHARACTERS

    companion object {
        /** More than the folded card's lines hold at the default text size, so that a fold always hides something there. */
        const val MAX_FOLDED_CHARACTERS = 300
        const val MAX_FOLDED_ITEMS = 3

        /** Null when [data], a notice's extra keys as JSON, has no summary this build can draw. */
        fun parse(data: String): CallSummary? {
            val facts = noticeFacts(data)?.takeIf { it.string("kind") == "call_summary" } ?: return null
            return CallSummary(
                text = facts.text("summary") ?: return null,
                title = facts.text("title"),
                decisionsTitle = facts.text("decisions_title"),
                decisions = items(facts.strings("decisions")) ?: return null,
                actionItemsTitle = facts.text("action_items_title"),
                actionItems = items(facts.strings("action_items")) ?: return null,
            )
        }

        private fun items(raw: List<String>?): List<String>? = raw?.map { it.trim() }?.filter { it.isNotEmpty() }

        private val grapheme = Regex("\\X")

        /** As the reader counts them: an emoji of several code points is one. */
        private fun characterCount(text: String): Int = grapheme.findAll(text).count()
    }
}
