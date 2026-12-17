/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

internal fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

internal fun Char.isAsciiAlphanumeric(): Boolean = isAsciiLetter() || this in '0'..'9'

internal fun Char.isAsciiHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

internal fun Char.isAsciiPunctuation(): Boolean = this in '!'..'/' || this in ':'..'@' || this in '['..'`' || this in '{'..'~'

/** cmark's `cmark_isspace`: ASCII only. */
internal fun isCmarkSpace(char: Char): Boolean = char == ' ' || char in '\t'..'\r'

internal fun isUnicodeSpace(codePoint: Int): Boolean = codePoint == 9 || codePoint == 10 || codePoint == 12 || codePoint == 13 ||
    Character.getType(codePoint) == Character.SPACE_SEPARATOR.toInt()

/** CommonMark before 0.31, as iOS has it: a currency sign isn't punctuation, but all of ASCII's marks are. */
internal fun isUnicodePunctuation(codePoint: Int): Boolean = when (Character.getType(codePoint).toByte()) {
    Character.CONNECTOR_PUNCTUATION,
    Character.DASH_PUNCTUATION,
    Character.START_PUNCTUATION,
    Character.END_PUNCTUATION,
    Character.INITIAL_QUOTE_PUNCTUATION,
    Character.FINAL_QUOTE_PUNCTUATION,
    Character.OTHER_PUNCTUATION -> true
    else -> codePoint < 128 && codePoint.toChar().isAsciiPunctuation()
}
