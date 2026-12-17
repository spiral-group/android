/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

import java.io.ByteArrayOutputStream

/**
 * The parts of a URI the links look at.
 *
 * @property scheme lower-cased.
 * @property authority as written; null when the URI has none, empty in `spiral:///…`.
 * @property path percent-decoded as a whole, so that `%2F` is a separator, as on iOS. `Uri.pathSegments` splits first and decodes after.
 * Null when an escape is malformed.
 */
internal class UriParts private constructor(
    val scheme: String,
    val authority: String?,
    val path: String?,
) {
    /** Lower-cased and without user info and port; null when there is none to read. */
    val host: String?
        get() = authority
            ?.takeUnless { '\\' in it }
            ?.let { hostAndPort.matchEntire(it.substringAfterLast('@')) }
            ?.let { percentDecode(it.groupValues[1]) }
            ?.lowercase()

    companion object {
        // RFC 3986, appendix B, up to the path. Port, query and fragment say nothing here.
        private val uri = Regex("^([A-Za-z][A-Za-z0-9+.-]*):(?://([^/?#]*))?([^?#]*)")

        private val hostAndPort = Regex("([^:]*)(?::[0-9]*)?")

        fun parse(text: String): UriParts? {
            val match = uri.find(text) ?: return null
            val (scheme, _, path) = match.destructured
            return UriParts(
                scheme = scheme.lowercase(),
                authority = match.groups[2]?.value,
                path = percentDecode(path),
            )
        }
    }
}

private const val ESCAPE_LENGTH = 3
private const val HEX = 16

/** The decoded text, or null when an escape is malformed. Bytes that aren't UTF-8 become U+FFFD, which no part of a link allows. */
internal fun percentDecode(text: String): String? {
    if ('%' !in text) return text
    val bytes = ByteArrayOutputStream(text.length)
    var index = 0
    while (index < text.length) {
        if (text[index] == '%') {
            val escape = text.substring(index, minOf(index + ESCAPE_LENGTH, text.length))
            if (!isEscape(escape)) return null
            bytes.write(escape.drop(1).toInt(HEX))
            index += ESCAPE_LENGTH
        } else {
            val end = text.indexOf('%', index).takeIf { it >= 0 } ?: text.length
            bytes.write(text.substring(index, end).toByteArray())
            index = end
        }
    }
    return String(bytes.toByteArray(), Charsets.UTF_8)
}

private fun isEscape(text: String) = text.length == ESCAPE_LENGTH && text.drop(1).all { it.isAsciiHexDigit() }

private fun Char.isAsciiHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
