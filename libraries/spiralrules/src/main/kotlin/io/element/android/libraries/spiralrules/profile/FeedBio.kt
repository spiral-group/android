/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.profile

import java.text.BreakIterator
import java.text.Normalizer

/**
 * The author's bio, the profile field [FIELD_NAME] (`FeedBio.swift`). The backend runs it through `normalise_bio` at every page; the editor
 * applies the same rules before it saves, so what the person types is what others see.
 *
 * Characters are counted as a person counts them, with `java.text.BreakIterator` (ICU on Android). Before Android 10 its ICU counts some
 * emoji sequences differently from the server's: the field stops by this count, and a refusal by the server is a failed save.
 */
object FeedBio {
    const val FIELD_NAME = "io.spiral.bio"

    /** The backend's `MAX_BIO_GRAPHEMES`. */
    const val MAX_LENGTH = 160

    private const val ZERO_WIDTH_JOINER = 0x200D
    private val tagCharacters = 0xE0020..0xE007F
    private const val NEXT_LINE = 0x85

    /**
     * The backend's `normalise_bio` without its cut at [MAX_LENGTH]: NFKC, every white space (newlines too) a space, control and format
     * characters dropped (but the emoji joiner and the tag characters), runs of spaces one space, trimmed. Empty when nothing is left.
     */
    fun normalised(raw: String): String {
        val folded = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val out = StringBuilder(folded.length)
        var index = 0
        while (index < folded.length) {
            val codePoint = folded.codePointAt(index)
            when {
                isWhiteSpace(codePoint) -> out.append(' ')
                !isDropped(codePoint) -> out.appendCodePoint(codePoint)
            }
            index += Character.charCount(codePoint)
        }
        return out.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** How many characters [raw] has once normalised. */
    fun count(raw: String): Int = characters(normalised(raw)).size

    fun fits(raw: String): Boolean = count(raw) <= MAX_LENGTH

    /**
     * What an edit from [old] to [new] keeps within [MAX_LENGTH]: what was typed or pasted is cut on a character boundary, so typing at
     * the limit adds nothing and a paste keeps what fits, wherever the caret was. Should the rest be over the limit already (a stored bio
     * longer than it), the whole is cut from its end.
     */
    fun limited(new: String, old: String): String {
        if (fits(new)) return new
        val oldCharacters = characters(old)
        val newCharacters = characters(new)
        val shared = minOf(oldCharacters.size, newCharacters.size)
        var headCount = 0
        while (headCount < shared && oldCharacters[headCount] == newCharacters[headCount]) headCount++
        var tailCount = 0
        while (tailCount < shared - headCount &&
            oldCharacters[oldCharacters.size - 1 - tailCount] == newCharacters[newCharacters.size - 1 - tailCount]
        ) {
            tailCount++
        }
        val head = newCharacters.subList(0, headCount).joinToString("")
        val tail = newCharacters.subList(newCharacters.size - tailCount, newCharacters.size).joinToString("")
        val typed = newCharacters.subList(headCount, newCharacters.size - tailCount)
        val inserted = longestPrefix(typed) { head + it + tail }
        val edited = head + inserted + tail
        return if (fits(edited)) edited else longestPrefix(newCharacters) { it }
    }

    /** By bisection: a longer prefix never counts fewer characters once normalised. */
    private fun longestPrefix(characters: List<String>, asText: (String) -> String): String {
        var low = 0
        var high = characters.size
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (fits(asText(characters.subList(0, middle).joinToString("")))) low = middle else high = middle - 1
        }
        return characters.subList(0, low).joinToString("")
    }

    private fun characters(text: String): List<String> {
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(text)
        val result = mutableListOf<String>()
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            result += text.substring(start, end)
            start = end
            end = iterator.next()
        }
        return result
    }

    /** Unicode's White_Space: the separators, tab to carriage return, and NEL. */
    private fun isWhiteSpace(codePoint: Int): Boolean =
        Character.isSpaceChar(codePoint) || codePoint in 0x09..0x0D || codePoint == NEXT_LINE

    /** The backend's `is_control() || is_dropped_format(c)`; U+200D and the tag characters stay, emoji are built from them. */
    private fun isDropped(codePoint: Int): Boolean = when (Character.getType(codePoint).toByte()) {
        Character.CONTROL -> true
        Character.FORMAT -> codePoint != ZERO_WIDTH_JOINER && codePoint !in tagCharacters
        else -> false
    }
}
