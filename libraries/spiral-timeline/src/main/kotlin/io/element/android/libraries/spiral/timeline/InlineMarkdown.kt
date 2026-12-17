/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** A stretch of a line that looks the same throughout. */
internal data class InlineRun(
    val text: String,
    val isCode: Boolean = false,
    val isStrike: Boolean = false,
    val isEmphasis: Boolean = false,
    val isStrong: Boolean = false,
    val link: String? = null,
    /** Both stand alone, as they do on iOS. */
    val isHtml: Boolean = false,
    val isImage: Boolean = false,
) {
    val isFormatted: Boolean get() = isCode || isStrike || isEmphasis || isStrong || link != null
}

/**
 * The inline half of CommonMark for one line, with GFM's strikethrough and bare links, as Foundation's
 * `inlineOnlyPreservingWhitespace` reads it on iOS (cmark-gfm). No blocks, no reference links; an image is its alt text, and HTML stays text.
 *
 * Every position is read a bounded number of times: a code span's end, an HTML construct's end and an emphasis opener that were looked for
 * and not found aren't looked for again.
 */
internal object InlineMarkdown {
    fun runs(line: String): List<InlineRun> = InlineParser(line.replace('\u0000', '\uFFFD')).parse()
}

private enum class NodeKind {
    Text,
    Code,
    Html,
    EmphasisStart,
    EmphasisEnd,
    StrongStart,
    StrongEnd,
    StrikeStart,
    StrikeEnd,
    LinkStart,
    LinkEnd,
    ImageStart,
    ImageEnd,

    /** Keeps the texts on either side of it apart. */
    Split,
}

/** The line as a flat list. A pair of emphasis marks becomes a start and an end in it, so that depth never becomes recursion. */
private class Node(kind: NodeKind, var text: String = "") {
    var kind = kind
        private set
    var previous: Node? = null
    var next: Node? = null

    /** A link's address, on its start. */
    var url: String? = null

    /** From a text of marks to what they mean. */
    fun become(newKind: NodeKind) {
        kind = newKind
        text = ""
    }
}

private fun Node.applyTo(style: InlineRun): InlineRun = when (kind) {
    NodeKind.EmphasisStart -> style.copy(isEmphasis = true)
    NodeKind.EmphasisEnd -> style.copy(isEmphasis = false)
    NodeKind.StrongStart -> style.copy(isStrong = true)
    NodeKind.StrongEnd -> style.copy(isStrong = false)
    NodeKind.StrikeStart -> style.copy(isStrike = true)
    NodeKind.StrikeEnd -> style.copy(isStrike = false)
    else -> style
}

/** A run of `*`, `_` or `~` that may open or close. */
private class Delimiter(
    val mark: Char,
    val node: Node,
    val position: Int,
    val length: Int,
    val canOpen: Boolean,
    val canClose: Boolean,
) {
    var previous: Delimiter? = null
    var next: Delimiter? = null

    fun unlink() {
        previous?.next = next
        next?.previous = previous
    }
}

private enum class BracketKind { Link, Image, Attribute }

/** An open `[`, `![` or `^[`. */
private class Bracket(val kind: BracketKind, val node: Node, val position: Int, val previous: Bracket?) {
    var isActive = true
        private set

    /** GFM makes no bare link inside what may yet become a link's or an image's text. */
    val stopsAutolinks: Boolean = kind != BracketKind.Attribute || previous?.stopsAutolinks == true

    fun deactivate() {
        isActive = false
    }
}

private class InlineParser(private val line: String) {
    private var position = 0
    private val pending = StringBuilder()
    private val head = Node(NodeKind.Split)
    private var tail = head
    private var lastDelimiter: Delimiter? = null
    private var lastBracket: Bracket? = null

    /** Where the last backtick run of each length starts, read once. */
    private val lastBackticks: IntArray by lazy { lastBacktickRuns() }

    fun parse(): List<InlineRun> {
        while (position < line.length) {
            parseNext()
        }
        flush()
        pairDelimiters(bottom = 0)
        return flatten()
    }

    private fun parseNext() {
        when (val char = line[position]) {
            '`' -> parseBackticks()
            '\\' -> parseBackslash()
            '&' -> parseEntity()
            '<' -> parseAngle()
            '*', '_' -> parseEmphasisMarks(char)
            '~' -> parseTildes()
            '[' -> pushBracket(BracketKind.Link, "[")
            '!' -> if (peek(1) == '[' && peek(2) != '^') pushBracket(BracketKind.Image, "![") else take(1)
            '^' -> if (peek(1) == '[') pushBracket(BracketKind.Attribute, "^[") else take(1)
            ']' -> closeBracket()
            ':' -> if (!parseBareUrl()) take(1)
            'w' -> if (!parseBareWww()) take(1)
            else -> take(1)
        }
    }

    // Nodes

    private fun peek(offset: Int): Char? = line.getOrNull(position + offset)

    private fun take(count: Int) {
        pending.append(line, position, position + count)
        position += count
    }

    private fun flush() {
        if (pending.isNotEmpty()) {
            append(Node(NodeKind.Text, pending.toString()))
            pending.setLength(0)
        }
    }

    private fun append(node: Node): Node {
        insertAfter(tail, node)
        return node
    }

    private fun appendFlushed(node: Node): Node {
        flush()
        return append(node)
    }

    private fun insertAfter(node: Node, added: Node) {
        added.previous = node
        added.next = node.next
        node.next?.previous = added
        node.next = added
        if (tail === node) tail = added
    }

    private fun insertBefore(node: Node, added: Node) = insertAfter(checkNotNull(node.previous), added)

    private fun appendLink(text: String, url: String) {
        appendFlushed(Node(NodeKind.LinkStart).also { it.url = url })
        append(Node(NodeKind.Text, text))
        append(Node(NodeKind.LinkEnd))
    }

    // Code, escapes, entities

    private fun parseBackticks() {
        val length = runLength('`')
        if (length > MAX_BACKTICKS || lastBackticks[length] <= position) {
            take(length)
            return
        }
        val start = position + length
        var end = line.indexOf('`', start)
        while (end >= 0) {
            val closing = runLength('`', end)
            if (closing == length) break
            end = line.indexOf('`', end + closing)
        }
        check(end >= 0) { "The closing run is known to be there" }
        val content = line.substring(start, end)
        val isPadded = content.length > 1 && content.first() == ' ' && content.last() == ' ' && content.any { it != ' ' }
        appendFlushed(Node(NodeKind.Code, if (isPadded) content.substring(1, content.length - 1) else content))
        position = end + length
    }

    private fun lastBacktickRuns(): IntArray {
        val last = IntArray(MAX_BACKTICKS + 1) { -1 }
        var index = line.indexOf('`')
        while (index >= 0) {
            val length = runLength('`', index)
            if (length <= MAX_BACKTICKS) last[length] = index
            index = line.indexOf('`', index + length)
        }
        return last
    }

    private fun runLength(char: Char, start: Int = position, limit: Int = line.length): Int {
        val last = minOf(line.length, start + limit)
        var end = start
        while (end < last && line[end] == char) end++
        return end - start
    }

    private fun parseBackslash() {
        if (peek(1)?.isAsciiPunctuation() == true) {
            pending.append(line[position + 1])
            position += 2
        } else {
            take(1)
        }
    }

    private fun parseEntity() {
        val entity = entityAt(line, position)
        if (entity == null) {
            take(1)
        } else {
            pending.append(entity.text)
            position += entity.length
        }
    }

    // Angle brackets

    private fun parseAngle() {
        val start = position + 1
        uriAutolinkEnd(line, start)?.let { end ->
            val address = line.substring(start, end)
            appendLink(unescapeEntities(address), unescapeEntities(address.trim(::isCmarkSpace)))
            position = end + 1
            return
        }
        emailAutolinkEnd(line, start)?.let { end ->
            val address = line.substring(start, end)
            appendLink(unescapeEntities(address), "mailto:" + unescapeEntities(address))
            position = end + 1
            return
        }
        val end = html.end(start)
        if (end == null) {
            take(1)
        } else {
            appendFlushed(Node(NodeKind.Html, line.substring(position, end)))
            position = end
        }
    }

    private val html = HtmlScanner(line)

    // Emphasis

    private fun parseEmphasisMarks(mark: Char) {
        val start = position
        val length = runLength(mark)
        // A tilde beside the run is looked through, as it may go away itself.
        var before = start - 1
        while (before > 0 && line[before] == '~') before--
        var after = start + length
        while (after < line.length && line[after] == '~') after++
        val flanks = Flanks(before = codePointBefore(before + 1).skipping('~'), after = codePointAt(after).skipping('~'))
        val canOpen: Boolean
        val canClose: Boolean
        if (mark == '_') {
            canOpen = flanks.isLeft && (!flanks.isRight || flanks.hasPunctuationBefore)
            canClose = flanks.isRight && (!flanks.isLeft || flanks.hasPunctuationAfter)
        } else {
            canOpen = flanks.isLeft
            canClose = flanks.isRight
        }
        appendMarks(mark, length, canOpen, canClose, isPushed = canOpen || canClose)
    }

    private fun parseTildes() {
        val length = runLength('~', limit = MAX_TILDES)
        val flanks = Flanks(before = codePointBefore(position), after = codePointAt(position + length))
        appendMarks('~', length, flanks.isLeft, flanks.isRight, isPushed = length <= 2 && (flanks.isLeft || flanks.isRight))
    }

    private fun appendMarks(mark: Char, length: Int, canOpen: Boolean, canClose: Boolean, isPushed: Boolean) {
        val node = appendFlushed(Node(NodeKind.Text, line.substring(position, position + length)))
        position += length
        if (isPushed) {
            val delimiter = Delimiter(mark, node, position, length, canOpen, canClose)
            delimiter.previous = lastDelimiter
            lastDelimiter?.next = delimiter
            lastDelimiter = delimiter
        }
    }

    private fun codePointBefore(index: Int): Int = if (index <= 0) NEWLINE else line.codePointBefore(index)

    private fun codePointAt(index: Int): Int = if (index >= line.length) NEWLINE else line.codePointAt(index)

    private fun Int.skipping(char: Char): Int = if (this == char.code) NEWLINE else this

    private fun remove(delimiter: Delimiter) {
        delimiter.unlink()
        if (lastDelimiter === delimiter) lastDelimiter = delimiter.previous
    }

    /** CommonMark's `process_emphasis` over the runs after [bottom]. */
    private fun pairDelimiters(bottom: Int) {
        val openersBottom = IntArray(MARKS.length * 3) { bottom }
        var closer: Delimiter? = null
        var candidate = lastDelimiter
        while (candidate != null && candidate.position >= bottom) {
            closer = candidate
            candidate = candidate.previous
        }
        while (closer != null) {
            if (!closer.canClose) {
                closer = closer.next
                continue
            }
            val slot = MARKS.indexOf(closer.mark) * 3 + closer.length % 3
            val opener = openerOf(closer, maxOf(bottom, openersBottom[slot]))
            val current = closer
            closer = when {
                opener == null -> current.next
                current.mark == '~' -> strike(opener, current)
                else -> emphasise(opener, current)
            }
            if (opener == null) {
                openersBottom[slot] = current.position
                if (!current.canOpen) remove(current)
            }
        }
        while (lastDelimiter.let { it != null && it.position >= bottom }) {
            remove(checkNotNull(lastDelimiter))
        }
    }

    private fun openerOf(closer: Delimiter, bottom: Int): Delimiter? {
        var opener = closer.previous
        while (opener != null && opener.position >= bottom) {
            if (opener.canOpen && opener.mark == closer.mark) {
                val isOneSided = !closer.canOpen && !opener.canClose
                if (isOneSided || closer.length % 3 == 0 || (opener.length + closer.length) % 3 != 0) return opener
            }
            opener = opener.previous
        }
        return null
    }

    private fun emphasise(opener: Delimiter, closer: Delimiter): Delimiter? {
        val isStrong = opener.node.text.length >= 2 && closer.node.text.length >= 2
        val used = if (isStrong) 2 else 1
        opener.node.text = opener.node.text.drop(used)
        closer.node.text = closer.node.text.drop(used)
        removeBetween(opener, closer)
        insertAfter(opener.node, Node(if (isStrong) NodeKind.StrongStart else NodeKind.EmphasisStart))
        insertBefore(closer.node, Node(if (isStrong) NodeKind.StrongEnd else NodeKind.EmphasisEnd))
        if (opener.node.text.isEmpty()) remove(opener)
        if (closer.node.text.isNotEmpty()) return closer
        remove(closer)
        return closer.next
    }

    /** Runs of one and two tildes aren't a pair; both are then spent. */
    private fun strike(opener: Delimiter, closer: Delimiter): Delimiter? {
        val next = closer.next
        if (opener.length == closer.length) {
            opener.node.become(NodeKind.StrikeStart)
            closer.node.become(NodeKind.StrikeEnd)
        }
        removeBetween(opener, closer)
        remove(closer)
        remove(opener)
        return next
    }

    private fun removeBetween(opener: Delimiter, closer: Delimiter) {
        var delimiter = closer.previous
        while (delimiter != null && delimiter !== opener) {
            val previous = delimiter.previous
            remove(delimiter)
            delimiter = previous
        }
    }

    // Brackets

    private fun pushBracket(kind: BracketKind, mark: String) {
        val node = appendFlushed(Node(NodeKind.Text, mark))
        position += mark.length
        lastBracket = Bracket(kind, node, position, lastBracket)
    }

    private fun closeBracket() {
        val bracket = lastBracket
        position++
        if (bracket == null) {
            pending.append(']')
            return
        }
        lastBracket = bracket.previous
        val target = when {
            !bracket.isActive || peek(0) != '(' -> null
            bracket.kind == BracketKind.Attribute -> attributesAt(line, position)
            else -> linkTargetAt(line, position)
        }
        if (target == null) {
            pending.append(']')
            return
        }
        position = target.end
        if (bracket.kind == BracketKind.Link) {
            bracket.node.become(NodeKind.LinkStart)
            bracket.node.url = target.url
            appendFlushed(Node(NodeKind.LinkEnd))
            deactivateLinkBrackets()
        } else {
            val isImage = bracket.kind == BracketKind.Image
            bracket.node.become(if (isImage) NodeKind.ImageStart else NodeKind.Split)
            appendFlushed(Node(if (isImage) NodeKind.ImageEnd else NodeKind.Split))
        }
        pairDelimiters(bottom = bracket.position)
    }

    /** No link in a link. */
    private fun deactivateLinkBrackets() {
        var bracket = lastBracket
        while (bracket != null) {
            if (bracket.kind == BracketKind.Link) {
                if (!bracket.isActive) break
                bracket.deactivate()
            }
            bracket = bracket.previous
        }
    }

    // Bare links

    private fun parseBareUrl(): Boolean {
        if (lastBracket?.stopsAutolinks == true || !line.startsWith("://", position)) return false
        var start = position
        while (start > 0 && line[start - 1].isAsciiLetter()) start--
        if (BARE_SCHEMES.none { line.startsWith(it, start, ignoreCase = true) && start + it.length == position + 3 }) return false
        if (position + 3 >= line.length || !isHostCharacter(line.codePointAt(position + 3))) return false
        val domain = domainLength(line, position + 3, needsDot = false)
        if (domain == 0) return false
        val end = bareLinkEnd(line, position, position + 3 + domain)
        pending.setLength(pending.length - (position - start))
        val address = line.substring(start, end)
        appendLink(address, address)
        position = end
        return true
    }

    private fun parseBareWww(): Boolean {
        if (lastBracket?.stopsAutolinks == true || !line.startsWith("www.", position)) return false
        if (position > 0 && line[position - 1] !in "*_~(" && !isCmarkSpace(line[position - 1])) return false
        val domain = domainLength(line, position, needsDot = true)
        if (domain == 0) return false
        val end = bareLinkEnd(line, position, position + domain)
        if (end == position) return false
        val address = line.substring(position, end)
        appendLink(address, "http://$address")
        position = end
        return true
    }

    // Runs

    private fun flatten(): List<InlineRun> {
        val runs = RunBuilder()
        val text = StringBuilder()
        // Not counters: on iOS the end of an inner pair is the end of it all.
        var style = InlineRun(text = "")
        // The link or image everything up to its end belongs to, as plain text.
        var whole: Node? = null
        var depth = 0

        fun flush() {
            val start = whole
            if (start == null) {
                splitEmails(text.toString()).forEach { runs.add(style.copy(text = it.text, link = it.url?.let(MarkdownUrl::absolute))) }
            } else {
                runs.add(style.copy(text = text.toString(), link = start.url?.let(MarkdownUrl::absolute), isImage = start.kind == NodeKind.ImageStart))
            }
            text.setLength(0)
        }

        var node = head.next
        while (node != null) {
            when (node.kind) {
                NodeKind.Text -> text.append(node.text)
                NodeKind.LinkStart, NodeKind.ImageStart -> if (depth++ == 0) {
                    flush()
                    whole = node
                }
                NodeKind.LinkEnd, NodeKind.ImageEnd -> if (--depth == 0) {
                    flush()
                    whole = null
                }
                else -> if (depth > 0) {
                    text.append(node.text)
                } else {
                    flush()
                    style = node.applyTo(style)
                    runs.add(style.copy(text = node.text, isCode = node.kind == NodeKind.Code, isHtml = node.kind == NodeKind.Html))
                }
            }
            node = node.next
        }
        flush()
        return runs.build()
    }

    private companion object {
        const val MARKS = "*_~"
        const val MAX_BACKTICKS = 80
        const val MAX_TILDES = 100
        const val NEWLINE = 10
        val BARE_SCHEMES = listOf("http://", "https://", "ftp://")
    }
}

/** What is on either side of a run of marks. */
private class Flanks(before: Int, after: Int) {
    private val hasSpaceBefore = isUnicodeSpace(before)
    private val hasSpaceAfter = isUnicodeSpace(after)
    val hasPunctuationBefore = isUnicodePunctuation(before)
    val hasPunctuationAfter = isUnicodePunctuation(after)
    val isLeft = !hasSpaceAfter && (!hasPunctuationAfter || hasSpaceBefore || hasPunctuationBefore)
    val isRight = !hasSpaceBefore && (!hasPunctuationBefore || hasSpaceAfter || hasPunctuationAfter)
}

/** Merges neighbours that look the same. */
private class RunBuilder {
    private val runs = mutableListOf<InlineRun>()
    private val text = StringBuilder()
    private var current: InlineRun? = null

    fun add(run: InlineRun) {
        if (run.text.isEmpty()) return
        val style = run.copy(text = "")
        if (style != current) {
            finish()
            current = style
        }
        text.append(run.text)
    }

    private fun finish() {
        current?.let { runs += it.copy(text = text.toString()) }
        text.setLength(0)
    }

    fun build(): List<InlineRun> {
        finish()
        return runs
    }
}
