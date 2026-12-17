/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import java.net.IDN

/** An address as iOS's `URL(string:)` prints it, which is what stands after a link's text. */
internal object MarkdownUrl {
    /** Null when it isn't an address: the link then isn't one. */
    fun absolute(raw: String): String? {
        if (raw.isEmpty()) return null
        val schemeEnd = schemeEnd(raw)
        val scheme = if (schemeEnd == null) "" else raw.substring(0, schemeEnd + 1)
        val hierarchy = raw.drop(scheme.length)
        val fragmentStart = hierarchy.indexOf('#')
        val beforeFragment = if (fragmentStart < 0) hierarchy else hierarchy.substring(0, fragmentStart)
        val queryStart = beforeFragment.indexOf('?')
        val beforeQuery = if (queryStart < 0) beforeFragment else beforeFragment.substring(0, queryStart)
        val pathStart = if (beforeQuery.startsWith("//")) beforeQuery.indexOf('/', 2).takeIf { it >= 0 } ?: beforeQuery.length else 0

        val path = beforeQuery.substring(pathStart)
        val encodedPath = encoded(path, "/:@")
        // A colon in the first segment reads as a scheme's: iOS lets one by only where nothing had to be encoded.
        val hasColonInFirstSegment = pathStart == 0 && path.substringBefore('/').indexOf(':') > 0
        if (scheme.isEmpty() && hasColonInFirstSegment && encodedPath != path) return null
        return buildString {
            append(scheme)
            if (pathStart > 0) append("//").append(authority(beforeQuery.substring(2, pathStart), isNamed = scheme.isNotEmpty()) ?: return null)
            append(encodedPath)
            if (queryStart >= 0) append('?').append(encoded(beforeFragment.substring(queryStart + 1), "/:@?"))
            if (fragmentStart >= 0) append('#').append(encoded(hierarchy.substring(fragmentStart + 1), "/:@?"))
        }
    }

    /** Where the scheme's colon is. */
    private fun schemeEnd(raw: String): Int? {
        val colon = raw.indexOfFirst { it in ":/?#" }
        if (colon <= 0 || raw[colon] != ':' || !raw[0].isAsciiLetter()) return null
        return colon.takeIf { raw.substring(0, it).all { char -> char.isAsciiAlphanumeric() || char in "+-." } }
    }

    private fun authority(raw: String, isNamed: Boolean): String? {
        val at = raw.lastIndexOf('@')
        val user = if (at < 0) "" else encoded(raw.substring(0, at), ":") + "@"
        val hostAndPort = raw.substring(at + 1)
        val colon = hostAndPort.indexOf(':', startIndex = hostAndPort.lastIndexOf(']') + 1)
        val host = if (colon < 0) hostAndPort else hostAndPort.substring(0, colon)
        val port = if (colon < 0) "" else hostAndPort.substring(colon)
        if (!port.drop(1).all { it in '0'..'9' }) return null
        return host(host, isNamed)?.let { user + it + port }
    }

    /** Where no scheme stands before it, iOS takes any host and encodes it as a path. */
    private fun host(raw: String, isNamed: Boolean): String? = when {
        raw.startsWith('[') -> raw.takeIf { it.endsWith(']') && isAllowed(it.substring(1, it.length - 1), ":") }
        !isNamed -> encoded(raw, "")
        raw.all { it < '' } -> raw.takeIf { isAllowed(it, "") }
        raw.any { it < '' && !isAllowed(it, "") } -> null
        raw.split('.').any { it.startsWith('-') || it.endsWith('-') } -> null
        else -> punycode(raw)
    }

    private fun punycode(raw: String): String? = try {
        IDN.toASCII(raw, IDN.ALLOW_UNASSIGNED)
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IndexOutOfBoundsException) {
        // What `java.net.IDN` throws on some strings of nothing but ignored characters.
        null
    }

    /** With everything outside RFC 3986's `unreserved`, its `sub-delims` and [also] as percent bytes. What is encoded already stays. */
    private fun encoded(raw: String, also: String): String {
        if (isAllowed(raw, also)) return raw
        return buildString {
            var index = 0
            while (index < raw.length) {
                if (isAllowed(raw, index, also)) {
                    append(raw[index++])
                } else {
                    val codePoint = raw.codePointAt(index)
                    for (byte in String(Character.toChars(codePoint)).encodeToByteArray()) {
                        append('%').append(HEX[byte.toInt() shr 4 and 0xF]).append(HEX[byte.toInt() and 0xF])
                    }
                    index += Character.charCount(codePoint)
                }
            }
        }
    }

    private fun isAllowed(raw: String, also: String): Boolean = raw.indices.all { isAllowed(raw, it, also) }

    private fun isAllowed(raw: String, index: Int, also: String): Boolean {
        val char = raw[index]
        if (char == '%') return raw.getOrNull(index + 1)?.isAsciiHexDigit() == true && raw.getOrNull(index + 2)?.isAsciiHexDigit() == true
        return isAllowed(char, also)
    }

    private fun isAllowed(char: Char, also: String): Boolean = char.isAsciiAlphanumeric() || char in "-._~!$&'()*+,;=" || char in also

    private const val HEX = "0123456789ABCDEF"
}
