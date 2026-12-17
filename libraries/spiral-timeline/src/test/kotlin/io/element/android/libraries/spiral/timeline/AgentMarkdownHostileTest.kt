/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.jsoup.Jsoup
import org.junit.Test
import kotlin.random.Random

class AgentMarkdownHostileTest {
    @Test(timeout = 60_000)
    fun `no random body throws or leaves its tags`() {
        val random = Random(SEED)
        repeat(10_000) {
            val body = List(random.nextInt(1, 120)) { PIECES.random(random) }.joinToString("")
            val html = AgentMarkdown.html(body) ?: return@repeat
            val elements = Jsoup.parseBodyFragment(html).body().select("*").drop(1)
            assertWithMessage(body).that(TAGS).containsAtLeastElementsIn(elements.map { it.tagName() }.toSet())
            assertWithMessage(body).that(elements.flatMap { it.attributes().asList() }).isEmpty()
        }
    }

    @Test(timeout = 60_000)
    fun `no line takes more than its length's time`() {
        // Forty times the longest line that is read: work that grows with the square of it wouldn't end.
        for (pattern in PATTERNS) {
            val line = pattern.repeat(LINE_LENGTH / pattern.length)
            for (hostile in listOf(line, "$line>", "$line)", "$line`", "a $line --->", "\"$line'")) {
                assertWithMessage(pattern).that(InlineMarkdown.runs(hostile)).isNotEmpty()
            }
        }
    }

    @Test(timeout = 60_000)
    fun `what opens and closes deeply stays a list`() {
        val depth = 100_000
        val pairs = mapOf("*a" to "b*", "**a" to "b**", "~a" to "b~", "[" to "](u)", "![" to "](u)", "^[" to "](u)", "_(" to ")_", "*_" to "_*")
        for ((opening, closing) in pairs) {
            val runs = InlineMarkdown.runs(opening.repeat(depth) + " x " + closing.repeat(depth))
            assertWithMessage(opening).that(runs.joinToString("") { it.text }).contains(" x ")
        }
    }

    @Test(timeout = 60_000)
    fun `64 KB in lines that can be read`() {
        for (line in listOf("> ", "- ", "1. ", "# ", "```", "**a", "* *a*")) {
            val body = (line + "x".repeat(40) + "\n").repeat(65_536 / (line.length + 41))
            assertThat(body.length).isAtLeast(60_001)
            assertWithMessage(line).that(AgentMarkdown.html(body)).isNull()
            assertWithMessage(line).that(AgentMarkdown.html(body.take(60_000))?.length ?: 0).isAtMost(200_000)
        }
    }

    private companion object {
        const val SEED = 20_261_125
        const val LINE_LENGTH = 800_000

        val TAGS = setOf("p", "ul", "ol", "li", "blockquote", "pre", "code", "strong", "em", "del", "br")

        val PIECES = "*_~[]()<>&`\\!^ abw.:/@;#-\"'\n\t".map { it.toString() } +
            listOf("\n- ", "\n1. ", "\n> ", "\n# ", "é", "👍", "\u00A0", "\u200B", "\uD83D", "\uDC4D", "\u0000", "\u2028", "٣", "```", "<script>", "&#x3c;") +
            """** *** ]( ![ ^[ <!-- --> <a_href=" </b> &amp; &lt;script&gt; https://a.example/ www.a.b a@b.example <https://x.y>""".split(' ')

        /** Between spaces; a `·` is a space. */
        val PATTERNS = """
            * _ ~ ~~· ` ``a` [ ![ ^[ ] [] ]( [a]( [a](b [a](<b [a](b·" [a](b·' [a](b·( [a](\( (( [a][ [a]b ! ^ \ \*
            < <a <a·b=" <a·b=' <a·b=c· <!-- <!--·-- <!--- <![CDATA[ <? <!A· </a· <a: <a@b <a@b. & &a &# &#x
            @ a@ a@b a@b. a@b.c a@b.c@ mailto: mailto:a@ xmpp:a@b.c/ www. www.a_ w : ://
            http:// http://a http://a_. http://a( http://a) http://a.; http://a&a; https://a.example/***
            *a· ·a* *a_ *a* a**b* **a·*b· a*** *_~ _a*b~ *·*· `a``b a` a · é 👍
        """.trimIndent().split(Regex("\\s+")).map { it.replace('·', ' ') }
    }
}
