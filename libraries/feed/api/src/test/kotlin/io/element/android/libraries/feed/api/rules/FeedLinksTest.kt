/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.rules

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.test.FeedVectors
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.robolectric.annotation.Config

class FeedLinksTest : RobolectricTest() {
    @Test
    fun `the links of W12 § 13`() = assertVectors()

    /** API 24–27 link with androidx's older pattern. */
    @Test
    @Config(sdk = [26])
    fun `the links of W12 § 13 on an older Android`() = assertVectors()

    @Test
    fun `the visible text is the link's, and a bare host opens over https`() {
        val text = "Read EXAMPLE.org/A and HTTPS://Example.com/B"
        val links = FeedLinks.find(text)
        assertThat(links.map { text.substring(it.start, it.end) }).containsExactly("EXAMPLE.org/A", "HTTPS://Example.com/B").inOrder()
        assertThat(links.map { it.url }).containsExactly("https://EXAMPLE.org/A", "HTTPS://Example.com/B").inOrder()
    }

    private fun assertVectors() {
        val cases = (FeedVectors.block("links") as JsonObject).getValue("cases") as JsonArray
        assertThat(cases).hasSize(7)
        val wrong = cases.map { it as JsonArray }.mapNotNull { case ->
            val text = (case[0] as JsonPrimitive).content
            val expected = (case[1] as JsonArray).map { (it as JsonPrimitive).content }
            val got = FeedLinks.find(text).map { it.url }
            "$text: got $got, expected $expected".takeIf { got != expected }
        }
        assertThat(wrong).isEmpty()
    }
}
