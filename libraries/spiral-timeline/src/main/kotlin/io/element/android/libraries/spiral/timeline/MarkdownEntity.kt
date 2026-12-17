/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import org.jsoup.nodes.Entities

internal data class MarkdownEntity(val text: String, val length: Int)

/** The HTML entity that starts with the `&` at [start]. */
internal fun entityAt(source: String, start: Int): MarkdownEntity? {
    var semicolon = start + 1
    val limit = minOf(source.length, start + MAX_ENTITY_LENGTH)
    while (semicolon < limit && source[semicolon] != ';') semicolon++
    if (semicolon == limit) return null
    val name = source.substring(start + 1, semicolon)
    val text = if (name.startsWith('#')) numericEntity(name.drop(1)) else namedEntity(name)
    return text?.let { MarkdownEntity(it, length = semicolon + 1 - start) }
}

private fun namedEntity(name: String): String? = name
    .takeIf { it.isNotEmpty() && it.all(Char::isAsciiAlphanumeric) }
    ?.let(Entities::getByName)
    ?.takeIf { it.isNotEmpty() }

private fun numericEntity(name: String): String? {
    val isHex = name.startsWith('x', ignoreCase = true)
    val digits = if (isHex) name.drop(1) else name
    if (digits.length !in 1..MAX_DIGITS || !digits.all { if (isHex) it.isAsciiHexDigit() else it in '0'..'9' }) return null
    val codePoint = digits.toLong(if (isHex) 16 else 10)
    val isCharacter = codePoint in 1..Character.MAX_CODE_POINT && codePoint !in 0xD800..0xDFFF
    return String(Character.toChars(if (isCharacter) codePoint.toInt() else 0xFFFD))
}

internal fun unescapeEntities(source: String): String {
    if ('&' !in source) return source
    return buildString {
        var index = 0
        while (index < source.length) {
            val entity = if (source[index] == '&') entityAt(source, index) else null
            if (entity == null) {
                append(source[index++])
            } else {
                append(entity.text)
                index += entity.length
            }
        }
    }
}

/** With both its ends. */
private const val MAX_ENTITY_LENGTH = 34
private const val MAX_DIGITS = 8
