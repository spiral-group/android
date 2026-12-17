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

class BubbleGroupsTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the groups of W3`() {
        for (vector in objectVectors("bubble_groups", count = 11)) {
            // A hidden event has no row to ask about.
            val rows = vector.texts("rows").filter { it != "hidden" }.mapIndexed(::row)
            expect.withMessage("$vector").that(BubbleGroups.positions(rows).map { it.name.lowercase() }).isEqualTo(vector.texts("groups"))
        }
    }

    private fun row(index: Int, notation: String): GroupRow {
        val bubble = Regex("([ab])@(\\d+)(r?)").matchEntire(notation)
            ?: return GroupRow("$index", "a", timestamp = 5_000, hasReactions = false, GroupRow.Kind.Other)
        val (sender, seconds, reactions) = bubble.destructured
        return GroupRow("$index", sender, seconds.toLong() * 1000, reactions.isNotEmpty(), GroupRow.Kind.Bubble)
    }

    @Test
    fun `no rows`() {
        assertThat(BubbleGroups.positions(emptyList())).isEmpty()
    }
}
