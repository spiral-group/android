/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** Finds CommonMark's inline HTML, whose insides aren't Markdown. An end that isn't in the rest of the line is looked for once. */
internal class HtmlScanner(private val source: String) {
    private val missing = mutableSetOf<String>()

    /** After the construct's `>`; [start] is after its `<`. */
    fun end(start: Int): Int? = when (source.getOrNull(start)) {
        '/' -> closingTagEnd(start)
        '?' -> endOf("?>", start + 1)
        '!' -> when {
            source.startsWith("!-->", start) -> start + 4
            source.startsWith("!--->", start) -> start + 5
            source.startsWith("!--", start) -> commentEnd(start + 3)
            source.startsWith("![CDATA[", start, ignoreCase = true) -> endOf("]]>", start + 8)
            else -> declarationEnd(start)
        }
        else -> openTagEnd(start)
    }

    private fun endOf(terminator: String, from: Int): Int? {
        if (terminator in missing) return null
        val found = source.indexOf(terminator, from)
        if (found >= 0) return found + terminator.length
        missing += terminator
        return null
    }

    /** Not the first `-->`: cmark takes two dashes and what follows them as one. */
    private fun commentEnd(from: Int): Int? {
        if (COMMENT in missing) return null
        var index = from
        while (index < source.length) {
            index += when {
                source[index] != '-' -> 1
                source.getOrNull(index + 1) != '-' -> 2
                source.getOrNull(index + 2) == '>' -> return index + 3
                else -> 3
            }
        }
        missing += COMMENT
        return null
    }

    private fun declarationEnd(start: Int): Int? {
        var index = start + 1
        while (index < source.length && source[index] in 'A'..'Z') index++
        if (index == start + 1 || skipSpaces(index) == index) return null
        return endOf(">", index)
    }

    private fun closingTagEnd(start: Int): Int? {
        val name = tagNameEnd(start + 1) ?: return null
        val end = skipSpaces(name)
        return (end + 1).takeIf { source.getOrNull(end) == '>' }
    }

    private fun openTagEnd(start: Int): Int? {
        var index = tagNameEnd(start) ?: return null
        while (true) {
            val attribute = skipSpaces(index)
            if (attribute == index || source.getOrNull(attribute)?.isAttributeNameStart() != true) {
                val end = if (source.getOrNull(attribute) == '/') attribute + 1 else attribute
                return (end + 1).takeIf { source.getOrNull(end) == '>' }
            }
            index = attribute
            while (index < source.length && source[index].isAttributeName()) index++
            val equals = skipSpaces(index)
            if (source.getOrNull(equals) == '=') {
                index = attributeValueEnd(skipSpaces(equals + 1)) ?: return null
            }
        }
    }

    private fun attributeValueEnd(start: Int): Int? {
        val quote = source.getOrNull(start) ?: return null
        if (quote == '"' || quote == '\'') return endOf(quote.toString(), start + 1)
        var index = start
        while (index < source.length && !isCmarkSpace(source[index]) && source[index] !in "\"'=<>`") index++
        return index.takeIf { it > start }
    }

    private fun tagNameEnd(start: Int): Int? {
        if (source.getOrNull(start)?.isAsciiLetter() != true) return null
        var index = start
        while (index < source.length && source[index].let { it.isAsciiAlphanumeric() || it == '-' }) index++
        return index
    }

    private fun skipSpaces(start: Int): Int {
        var index = start
        while (index < source.length && isCmarkSpace(source[index])) index++
        return index
    }

    private fun Char.isAttributeNameStart() = isAsciiLetter() || this == '_' || this == ':'

    private fun Char.isAttributeName() = isAsciiAlphanumeric() || this in "_:.-"

    private companion object {
        const val COMMENT = "-->"
    }
}
