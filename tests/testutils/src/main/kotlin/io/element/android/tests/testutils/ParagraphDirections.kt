/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.testutils

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection

/** The paragraph direction each drawn text exactly [text] is laid out in; fails when there is none. */
fun SemanticsNodeInteractionsProvider.paragraphDirectionsOf(text: String): List<ResolvedTextDirection> {
    val nodes = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
    check(nodes.isNotEmpty()) { "No text «$text» is drawn" }
    return nodes.map { node ->
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        results.single().getParagraphDirection(0)
    }
}
