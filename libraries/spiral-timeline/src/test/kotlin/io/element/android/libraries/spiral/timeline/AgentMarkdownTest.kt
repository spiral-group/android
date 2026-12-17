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

class AgentMarkdownTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the bodies of W3 as iOS renders them`() = expectVectors("agent_markdown", count = 78)

    @Test
    fun `the bodies of A15 as iOS renders them`() = expectVectors("agent_markdown_more", count = 54)

    /** Found by comparing random bodies with the iOS renderer, and iOS's output there. */
    @Test
    fun `the bodies of the comparison as iOS renders them`() = expectVectors("agent_markdown_compared", count = 339)

    private fun expectVectors(name: String, count: Int) {
        for (vector in objectVectors(name, count)) {
            val body = checkNotNull(vector.textOrNull("body"))
            expect.withMessage(body).that(AgentMarkdown.html(body)).isEqualTo(vector.textOrNull("html"))
        }
    }

    @Test
    fun `a mail link whose words differ from its address keeps where it goes`() {
        // The other side of W3 § 20.1's e-mail rule (iOS defect #26): another address, a query or other words.
        assertThat(AgentMarkdown.html("[write to me](mailto:a@b.example)")).isEqualTo("<p>write to me (mailto:a@b.example)</p>")
        assertThat(AgentMarkdown.html("[a@b.example](mailto:evil@c.example)")).isEqualTo("<p>a@b.example (mailto:evil@c.example)</p>")
        assertThat(AgentMarkdown.html("[a@b.example](mailto:a@b.example?subject=x)"))
            .isEqualTo("<p>a@b.example (mailto:a@b.example?subject=x)</p>")
    }

    @Test
    fun `a body or a line that is too long stays plain`() {
        val line = "**b** ".repeat(3_300)
        assertThat(AgentMarkdown.html(line)).startsWith("<p><strong>b</strong>")
        assertThat(AgentMarkdown.html(line + "x".repeat(20_001 - line.length))).isNull()
        assertThat(AgentMarkdown.html(List(3) { line }.joinToString("\n"))).isNotNull()
        assertThat(AgentMarkdown.html(List(4) { line }.joinToString("\n"))).isNull()
    }

    @Test
    fun `an image with nothing to say is nothing`() {
        // iOS has U+FFFC here, which it doesn't draw.
        assertThat(AgentMarkdown.html("a ![](https://u.example/) **b**")).isEqualTo("<p>a  <strong>b</strong></p>")
    }

    @Test
    fun `a domain goes by the older rules for its letters`() {
        // iOS has `xn--zca.example`. The text of the link says where it goes either way.
        assertThat(AgentMarkdown.html("[x](http://ß.example)")).isEqualTo("<p>x (http://ss.example)</p>")
    }

    @Test
    fun `the last bodies asked for are kept`() {
        val rendered = mutableListOf<String>()
        val cache = RenderCache(limit = 2) { body ->
            rendered += body
            body.takeIf { it != "plain" }
        }
        listOf("plain", "b", "plain", "c", "plain", "b", "c").forEach { assertThat(cache.html(it)).isEqualTo(it.takeIf { body -> body != "plain" }) }
        assertThat(rendered).containsExactly("plain", "b", "c", "b", "c").inOrder()
    }
}
