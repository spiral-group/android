/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

import java.text.BreakIterator
import java.util.Locale

/** Words somebody else chose, for a line of a notification: they begin no line of their own and don't turn the words round them. */
object SpiralOneLine {
    /** A longer name keeps its first 31 characters and gets «…», as iOS's `maxAccountNameLength`. */
    const val MAX_NAME_LENGTH = 32

    /** [text] on one line: each run of spaces and line breaks is one space; control, bidi and invisible characters are left out. */
    fun of(text: String): String {
        val line = StringBuilder()
        var isSpaceOwed = false
        for (char in text.codePoints()) {
            when {
                char.isSpace() -> isSpaceOwed = true
                char.isLeftOut() -> Unit
                else -> {
                    if (isSpaceOwed && line.isNotEmpty()) line.append(' ')
                    isSpaceOwed = false
                    line.appendCodePoint(char)
                }
            }
        }
        return line.toString()
    }

    /** A name on one line, [capped]; null when nothing of it would be seen. */
    fun name(text: String): String? = of(text).takeIf { line -> line.codePoints().anyMatch { it.isSeenAlone() } }?.let(::capped)

    /** [name] with at most [MAX_NAME_LENGTH] characters, as a person counts them. */
    fun capped(name: String): String {
        val characters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(name) }
        var count = 0
        var endOfKept = 0
        while (characters.next() != BreakIterator.DONE) {
            count++
            if (count == MAX_NAME_LENGTH - 1) endOfKept = characters.current()
            if (count > MAX_NAME_LENGTH) return name.substring(0, endOfKept).trim() + "…"
        }
        return name
    }

    // U+0085 is a line break that neither of the first two knows
    private fun Int.isSpace() = Character.isWhitespace(this) || Character.isSpaceChar(this) || this == 0x85

    private fun Int.isLeftOut() = Character.getType(this) == Character.CONTROL.toInt() || LEFT_OUT.any { this in it }

    /** Not a space, a mark that needs a letter, or a joiner or an emoji's tag, which are kept but draw nothing by themselves. */
    private fun Int.isSeenAlone() = !isSpace() && Character.getType(this) !in UNSEEN_ALONE && this !in EMOJI_TAGS

    private val EMOJI_TAGS = 0xE0020..0xE007F

    private val UNSEEN_ALONE = setOf(Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.FORMAT.toInt())

    /**
     * Unicode's characters that draw nothing, bidi controls among them, but those that words and emoji need: the joiners U+200C (Persian
     * is misspelt without it) and U+200D, variation selectors, and [EMOJI_TAGS].
     */
    private val LEFT_OUT = listOf(
        0xAD..0xAD, // soft hyphen
        0x34F..0x34F, // grapheme joiner
        0x61C..0x61C, // Arabic letter mark
        0x115F..0x1160, // Hangul fillers
        0x17B4..0x17B5, // Khmer inherent vowels
        0x180E..0x180E, // Mongolian vowel separator
        0x200B..0x200B, // zero-width space
        0x200E..0x200F, // direction marks
        0x202A..0x202E, // embeddings and overrides
        0x2060..0x206F, // word joiner, isolates
        0x2800..0x2800, // blank Braille
        0x3164..0x3164, // Hangul filler
        0xFEFF..0xFEFF, // byte order mark
        0xFFA0..0xFFA0, // halfwidth Hangul filler
        0xFFF0..0xFFFB, // interlinear controls
        0x1D173..0x1D17A, // musical controls
        0xE0000..0xE001F, // language tag
    )
}
