/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.tools.PublicTool
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsBannerItem
import org.junit.Test

/** W6 § 14's rotation vectors (A10: the banner's rotation stays the app's). */
class BannerSelectionTest {
    @Test
    fun `rotation and what stays selected`() {
        data class Case(val items: List<String>, val selected: String, val rotate: Int, val then: List<String>, val selectedAfter: String?)
        val cases = listOf(
            Case(listOf("a", "b", "c"), selected = "a", rotate = 4, then = listOf("a", "b", "c"), selectedAfter = "b"),
            Case(listOf("a", "b"), selected = "b", rotate = 0, then = listOf("x", "b"), selectedAfter = "b"),
            Case(listOf("a", "b"), selected = "b", rotate = 0, then = listOf("x", "y"), selectedAfter = "x"),
            Case(listOf("a"), selected = "a", rotate = 0, then = emptyList(), selectedAfter = null),
        )
        for (case in cases) {
            var banner = BannerSelection().withItems(items(case.items)).copy(selectedId = case.selected)
            repeat(case.rotate) { banner = banner.rotated() }
            assertThat(banner.withItems(items(case.then)).selectedId).isEqualTo(case.selectedAfter)
        }
    }

    @Test
    fun `a banner without items has nothing selected and doesn't rotate`() {
        assertThat(BannerSelection().rotated()).isEqualTo(BannerSelection())
        assertThat(BannerSelection().withItems(items(listOf("a"))).selectedId).isEqualTo("a")
    }

    private fun items(ids: List<String>) = ids.map { id ->
        ToolsBannerItem(
            id,
            "@assistant-a:h",
            "@a:h",
            PublicTool(id = id, kind = "simplify", trigger = "on_message", targetLanguage = null, label = ToolLabel(null))
        )
    }
}
