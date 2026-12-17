/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/**
 * An agent writes Markdown in a plain `body`. This is the HTML the timeline draws in its place (W3 § 7), with iOS's `SpiralAgentMarkdown` as
 * the reference: `agent_markdown.json` is its output.
 *
 * A link is never one here: its text is followed by where it goes, so that words can't hide an address. A bare address in the text is made
 * tappable by the timeline, as in any message.
 */
object AgentMarkdown {
    private const val MAX_BODY_LENGTH = 60_000
    private const val MAX_LINE_LENGTH = 20_000
    private const val CACHED_BODIES = 200

    /** Every build of the timeline asks again for each of an agent's rows. */
    private val cache = RenderCache(CACHED_BODIES, ::render)

    /** Null when [body] has no Markdown in it, or is too long to read: it then stays plain. */
    fun html(body: String): String? = cache.html(body)

    private fun render(body: String): String? {
        if (body.length > MAX_BODY_LENGTH) return null
        val lines = body.splitLines()
        if (lines.any { it.length > MAX_LINE_LENGTH }) return null
        return BlockRenderer().render(lines)
    }
}

/** The last [limit] bodies asked for, with what came of each: that can be nothing. */
internal class RenderCache(private val limit: Int, private val render: (String) -> String?) {
    private data class Rendered(val html: String?)

    private val rendered = LinkedHashMap<String, Rendered>(16, 0.75f, true)

    fun html(body: String): String? {
        synchronized(rendered) { rendered[body] }?.let { return it.html }
        val html = render(body)
        synchronized(rendered) {
            rendered[body] = Rendered(html)
            if (rendered.size > limit) rendered.remove(rendered.keys.first())
        }
        return html
    }
}

private enum class Block(val opening: String, val closing: String, val separator: String) {
    Paragraph("<p>", "</p>", "<br>"),
    Quote("<blockquote>", "</blockquote>", "<br>"),
    OrderedList("<ol>", "</ol>", ""),
    UnorderedList("<ul>", "</ul>", ""),
    Code("<pre><code>", "</code></pre>", "\n"),
}

private class BlockRenderer {
    private val html = StringBuilder()
    private var didFormat = false
    private var block: Block? = null
    private var linesInBlock = 0

    fun render(lines: List<String>): String? {
        for (line in lines) {
            if (block == Block.Code) renderCodeLine(line) else renderLine(line.trim(::isSwiftWhitespace))
        }
        close()
        return html.toString().takeIf { didFormat }
    }

    private fun renderCodeLine(line: String) {
        if (line.trim(::isSwiftWhitespace).startsWith(FENCE)) close() else appendLine(escapeHtml(line))
    }

    private fun renderLine(line: String) {
        val heading = headingText(line)
        when {
            // A structured reply has a blank line between its bullets: the list goes on.
            line.isEmpty() -> if (block != Block.OrderedList && block != Block.UnorderedList) close()
            line.startsWith(FENCE) -> {
                open(Block.Code)
                didFormat = true
            }
            heading != null -> {
                close()
                html.append("<p><strong>").append(inline(heading)).append("</strong></p>")
                didFormat = true
            }
            line.startsWithCharacter('>') -> {
                open(Block.Quote)
                appendLine(inline(line.drop(1).trim(::isSwiftWhitespace)))
                didFormat = true
            }
            else -> {
                val item = listItem(line)
                if (item == null) {
                    open(Block.Paragraph)
                    appendLine(inline(line))
                } else {
                    open(item.block)
                    appendLine("<li>${inline(item.text)}</li>")
                    didFormat = true
                }
            }
        }
    }

    private fun open(newBlock: Block) {
        if (block == newBlock) return
        close()
        block = newBlock
        html.append(newBlock.opening)
    }

    private fun close() {
        block?.let { html.append(it.closing) }
        block = null
        linesInBlock = 0
    }

    private fun appendLine(line: String) {
        if (linesInBlock > 0) html.append(checkNotNull(block).separator)
        html.append(line)
        linesInBlock++
    }

    private fun inline(line: String): String = buildString {
        for (run in InlineMarkdown.runs(line)) {
            var piece = escapeHtml(run.text)
            if (run.link != null && !wordsSayWhere(run.text, run.link)) piece += " (${escapeHtml(run.link)})"
            if (run.isCode) piece = "<code>$piece</code>"
            if (run.isStrike) piece = "<del>$piece</del>"
            if (run.isEmphasis) piece = "<em>$piece</em>"
            if (run.isStrong) piece = "<strong>$piece</strong>"
            if (run.isFormatted) didFormat = true
            append(piece)
        }
    }
}

/**
 * A link's words already say where it goes when they are its address: a bare URL, or a bare or angle-bracket e-mail address, which is
 * a `mailto:` link to itself (W3 § 20.1, iOS defect #26). A different address, a query or other words keep the suffix.
 */
private fun wordsSayWhere(words: String, link: String): Boolean = link == words || link == "mailto:$words"

private data class ListItem(val block: Block, val text: String)

private fun headingText(line: String): String? {
    val level = line.takeWhile { it == '#' }.length
    if (level !in 1..6 || line.getOrNull(level) != ' ' || isCombining(line, level + 1)) return null
    return line.drop(level).trim(::isSwiftWhitespace)
}

private fun listItem(line: String): ListItem? {
    if (line.getOrNull(1) == ' ' && line[0] in UNORDERED_MARKS && !isCombining(line, 2)) {
        return ListItem(Block.UnorderedList, line.drop(2))
    }
    var index = 0
    var digits = 0
    while (index < line.length && isSwiftNumber(line.codePointAt(index))) {
        index += Character.charCount(line.codePointAt(index))
        // "1️⃣" and a digit with an accent are one character each.
        while (isCombining(line, index)) index += Character.charCount(line.codePointAt(index))
        if (++digits > MAX_DIGITS) return null
    }
    val isMarked = digits > 0 && line.getOrNull(index).let { it == '.' || it == ')' } && line.getOrNull(index + 1) == ' '
    return if (isMarked && !isCombining(line, index + 2)) ListItem(Block.OrderedList, line.drop(index + 2)) else null
}

private fun String.startsWithCharacter(char: Char) = startsWith(char) && !isCombining(this, 1)

/** Whether what is at [index] belongs to the character before it, as Swift counts characters. */
private fun isCombining(line: String, index: Int): Boolean {
    if (index >= line.length) return false
    val codePoint = line.codePointAt(index)
    return codePoint == ZERO_WIDTH_JOINER || when (Character.getType(codePoint).toByte()) {
        Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
        else -> false
    }
}

/** Swift's `Character.isNumber`. */
private fun isSwiftNumber(codePoint: Int): Boolean = when (Character.getType(codePoint).toByte()) {
    Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
    else -> codePoint < Character.MIN_SUPPLEMENTARY_CODE_POINT && codePoint.toChar() in IDEOGRAPHIC_NUMBERS
}

/** Swift's `CharacterSet.whitespaces`, which has the zero width space in it. */
private fun isSwiftWhitespace(char: Char): Boolean =
    char == '\t' || char == '\u200B' || Character.getType(char) == Character.SPACE_SEPARATOR.toInt()

/** At every one of Swift's `CharacterSet.newlines`: a CR LF is two. */
private fun String.splitLines(): List<String> {
    val lines = mutableListOf<String>()
    var start = 0
    for (index in indices) {
        if (this[index] in "\n\u000B\u000C\r\u0085\u2028\u2029") {
            lines += substring(start, index)
            start = index + 1
        }
    }
    lines += substring(start)
    return lines
}

private fun escapeHtml(text: String): String = text
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")

private const val FENCE = "```"

/** "• " is what a structured reply has for a bullet. */
private const val UNORDERED_MARKS = "-*+•"
private const val MAX_DIGITS = 3
private const val ZERO_WIDTH_JOINER = 0x200D

/** The Han letters Unicode gives a numeric value. */
private const val IDEOGRAPHIC_NUMBERS =
    "㐅㒃㠪㭍一七万三两九二五亖京亿什仟仨伍佰俩倆億兆兩八六十千卄卅卌叁参參叄四壱壹幺廾廿弌弍弎弐拐拾捌柒洞漆玖百皕秭肆萬貮貳贰鈎钩阡陆陌陸零"
