/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** What follows a link's text: [end] is after its closing parenthesis. */
internal data class LinkTarget(val url: String, val end: Int)

/** `(address "title")` at [start]. The title is read and dropped. */
internal fun linkTargetAt(source: String, start: Int): LinkTarget? {
    val urlStart = skipSpaces(source, start + 1)
    val isInAngles = source.getOrNull(urlStart) == '<'
    val urlEnd = (if (isInAngles) angleAddressEnd(source, urlStart) else addressEnd(source, urlStart)) ?: return null
    val url = if (isInAngles) source.substring(urlStart + 1, urlEnd - 1) else source.substring(urlStart, urlEnd)
    val titleStart = skipSpaces(source, urlEnd)
    val titleEnd = if (titleStart == urlEnd) titleStart else titleEnd(source, titleStart)
    val end = skipSpaces(source, titleEnd)
    return if (source.getOrNull(end) == ')') LinkTarget(cleanAddress(url), end + 1) else null
}

/** `(anything)` at [start], what stands after `^[text]`. It says nothing about where the text goes. */
internal fun attributesAt(source: String, start: Int): LinkTarget? {
    var depth = 0
    var index = start + 1
    while (index < source.length) {
        when (source[index]) {
            '\\' -> index++
            '(' -> if (++depth > MAX_PARENTHESES) return null
            ')' -> if (depth-- == 0) return LinkTarget(url = "", end = index + 1)
        }
        index++
    }
    return null
}

private fun skipSpaces(source: String, start: Int): Int {
    var index = start
    while (index < source.length && isCmarkSpace(source[index])) index++
    return index
}

/** After the `>`. */
private fun angleAddressEnd(source: String, start: Int): Int? {
    var index = start + 1
    while (index < source.length) {
        when (source[index]) {
            '>' -> return index + 1
            '<' -> return null
            '\\' -> index++
        }
        index++
    }
    return null
}

private fun addressEnd(source: String, start: Int): Int? {
    var depth = 0
    var index = start
    while (index < source.length) {
        val char = source[index]
        when {
            char == '\\' && source.getOrNull(index + 1)?.isAsciiPunctuation() == true -> index++
            char == '(' -> if (++depth > MAX_PARENTHESES) return null
            char == ')' -> if (depth-- == 0) return index
            isCmarkSpace(char) -> return index.takeIf { it > start }
        }
        index++
    }
    return null
}

/** [start] itself when there is no title there. */
private fun titleEnd(source: String, start: Int): Int {
    val closing = when (source.getOrNull(start)) {
        '"' -> '"'
        '\'' -> '\''
        '(' -> ')'
        else -> return start
    }
    var index = start + 1
    while (index < source.length) {
        val char = source[index]
        when {
            char == '\\' && source.getOrNull(index + 1)?.isAsciiPunctuation() == true -> index++
            char == closing -> return index + 1
            char == '(' && closing == ')' -> return start
        }
        index++
    }
    return start
}

private fun cleanAddress(raw: String): String {
    val decoded = unescapeEntities(raw.trim(::isCmarkSpace))
    if ('\\' !in decoded) return decoded
    return buildString {
        var index = 0
        while (index < decoded.length) {
            if (decoded[index] == '\\' && decoded.getOrNull(index + 1)?.isAsciiPunctuation() == true) index++
            append(decoded[index++])
        }
    }
}

// <address>

/** Where the `>` of `<scheme:address>` is; [start] is after the `<`. */
internal fun uriAutolinkEnd(source: String, start: Int): Int? {
    var index = start
    if (source.getOrNull(index)?.isAsciiLetter() != true) return null
    while (index < source.length && source[index].let { it.isAsciiAlphanumeric() || it in ".+-" }) index++
    if (index - start !in 2..32 || source.getOrNull(index) != ':') return null
    while (index < source.length && source[index] > ' ' && source[index] !in "<>") index++
    return index.takeIf { source.getOrNull(it) == '>' }
}

/** Where the `>` of `<name@server>` is; [start] is after the `<`. */
internal fun emailAutolinkEnd(source: String, start: Int): Int? {
    var index = start
    while (index < source.length && source[index].let { it.isAsciiAlphanumeric() || it in ".!#$%&'*+/=?^_`{|}~-" }) index++
    if (index == start || source.getOrNull(index) != '@') return null
    do {
        val label = index + 1
        index = label
        while (index < source.length && source[index].let { it.isAsciiAlphanumeric() || it == '-' }) index++
        if (index - label !in 1..63 || source[label] == '-' || source[index - 1] == '-') return null
    } while (source.getOrNull(index) == '.')
    return index.takeIf { source.getOrNull(it) == '>' }
}

// Bare addresses

/** The letters of a domain that starts at [start]; 0 when it can't be one. Reads on to the line's end as GFM does. */
internal fun domainLength(source: String, start: Int, needsDot: Boolean): Int {
    val size = source.length - start
    // GFM counts bytes, and the second of a letter's bytes isn't a domain's.
    if (size > 0 && source[start] >= '') return if (needsDot) 0 else 1
    var dots = 0
    var underscoresBefore = 0
    var underscores = 0
    var index = 1
    while (index < size - 1) {
        var char = source[start + index]
        if (char == '\\' && index < size - 2) {
            index++
            char = source[start + index]
        }
        when {
            char == '_' -> underscores++
            char == '.' -> {
                underscoresBefore = underscores
                underscores = 0
                dots++
            }
            char != '-' && !(char < '\u0080' && isHostCharacter(char.code)) -> break
        }
        index++
    }
    return when {
        underscoresBefore + underscores > 0 && dots <= MAX_DOTS -> 0
        needsDot && dots == 0 -> 0
        else -> index
    }
}

internal fun isHostCharacter(codePoint: Int): Boolean = !isUnicodeSpace(codePoint) && !isUnicodePunctuation(codePoint)

/** The end of the bare address from [start]: up to a space or `<`, without what reads as the sentence's punctuation. */
internal fun bareLinkEnd(source: String, start: Int, domainEnd: Int): Int {
    var end = minOf(domainEnd, source.length)
    while (end < source.length && !isCmarkSpace(source[end]) && source[end] != '<') end++
    return trimmedLinkEnd(source, start, end)
}

private fun trimmedLinkEnd(source: String, start: Int, limit: Int): Int {
    var end = limit
    var opening = 0
    var closing = 0
    for (index in start until limit) {
        when (source[index]) {
            '<' -> {
                end = index
                break
            }
            '(' -> opening++
            ')' -> closing++
        }
    }
    while (end > start) {
        when (source[end - 1]) {
            ')' -> {
                if (closing <= opening) return end
                closing--
                end--
            }
            '?', '!', '.', ',', ':', '*', '_', '~', '\'', '"' -> end--
            ';' -> {
                var name = end - 2
                while (name > start && source[name].isAsciiLetter()) name--
                end = if (name in start until end - 2 && source[name] == '&') name else end - 1
            }
            else -> return end
        }
    }
    return end
}

internal data class EmailPiece(val text: String, val url: String?)

/** The text with its bare e-mail addresses apart. */
internal fun splitEmails(text: String): List<EmailPiece> {
    if ('@' !in text) return listOf(EmailPiece(text, url = null))
    val pieces = mutableListOf<EmailPiece>()
    var pieceStart = 0
    var from = 0
    var at = text.indexOf('@')
    while (at >= 0) {
        val email = emailAt(text, from, at)
        if (email.url != null) {
            pieces += EmailPiece(text.substring(pieceStart, email.start), url = null)
            pieces += EmailPiece(text.substring(email.start, email.end), email.url)
            pieceStart = email.end
        }
        from = email.end
        at = text.indexOf('@', from)
    }
    pieces += EmailPiece(text.substring(pieceStart), url = null)
    return pieces
}

/** With no [url], [end] is where to look on. */
private data class Email(val start: Int, val end: Int, val url: String?)

private fun emailAt(text: String, from: Int, at: Int): Email {
    var start = at
    var scheme: String? = null
    while (start > from) {
        val char = text[start - 1]
        val endingScheme = if (char == ':') EMAIL_SCHEMES.firstOrNull { endsWithScheme(text, from, start, it) } else null
        if (endingScheme == null && !char.isAsciiAlphanumeric() && char !in ".+-_") break
        scheme = endingScheme ?: scheme
        start--
    }
    if (start == at) return Email(start, end = at + 1, url = null)

    var end = at + 1
    var dots = 0
    while (end < text.length) {
        val char = text[end]
        when {
            char.isAsciiAlphanumeric() || char == '-' || char == '_' -> Unit
            char == '@' -> return Email(start, end = at + 1, url = null)
            char == '.' && text.getOrNull(end + 1)?.isAsciiAlphanumeric() == true -> dots++
            char == '/' && scheme == XMPP -> Unit
            else -> break
        }
        end++
    }
    val last = text[end - 1]
    val isDomain = end - at >= 2 && dots > 0 && last.isAsciiLetter()
    if (!isDomain) return Email(start, end, url = null)
    end = trimmedLinkEnd(text, at, end)
    val address = text.substring(start, end)
    return Email(start, end, url = if (scheme == null) "mailto:$address" else address)
}

private fun endsWithScheme(text: String, from: Int, end: Int, scheme: String): Boolean {
    val start = end - scheme.length
    if (start < from || !text.startsWith(scheme, start)) return false
    return start == from || !text[start - 1].isAsciiAlphanumeric()
}

private const val MAX_PARENTHESES = 32
private const val MAX_DOTS = 10
private const val XMPP = "xmpp:"
private val EMAIL_SCHEMES = listOf("mailto:", XMPP)
