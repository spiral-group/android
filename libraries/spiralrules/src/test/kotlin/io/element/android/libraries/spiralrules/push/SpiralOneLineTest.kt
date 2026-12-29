/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class SpiralOneLineTest {
    @Test
    fun `every break and run of spaces is one space`() {
        for (space in listOf("\n", "\r\n", "\t", "\u000B", "\u000C", "\u0085", "\u2028", "\u2029", "\u00A0", "\u3000", "  ", " \n\u200B\n ")) {
            assertWithMessage(space.codes()).that(SpiralOneLine.of("${space}a${space}b$space")).isEqualTo("a b")
        }
    }

    @Test
    fun `control, bidi and invisible characters are left out`() {
        val unseen = "\u0000\u0007\u001B\u007F\u00AD\u034F\u061C\u115F\u1160\u17B4\u180E\u200B\u200E\u200F\u202A\u202E\u2060\u2066\u2067\u2068\u2069\u206F" +
            "\u2800\u3164\uFEFF\uFFA0\uFFF9\uDB40\uDC01"
        for (char in unseen.codePoints().toArray()) {
            val text = String(Character.toChars(char))
            assertWithMessage(text.codes()).that(SpiralOneLine.of("a${text}b")).isEqualTo("ab")
            assertWithMessage(text.codes()).that(SpiralOneLine.name(" $text ")).isNull()
        }
    }

    @Test
    fun `emoji and scripts stay whole`() {
        val scotland = "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74\uDB40\uDC7F"
        for (text in listOf("👩‍👩‍👧", "❤️", scotland, "می‌روم", "אולנה", "नमस्ते", "김올레나", "É", "E\u0301")) {
            assertWithMessage(text.codes()).that(SpiralOneLine.of(text)).isEqualTo(text)
            assertWithMessage(text.codes()).that(SpiralOneLine.name(text)).isEqualTo(text)
        }
    }

    /** iPhone's own cases, `NotificationContentBuilderTests.aPassedOnNameIsOneShortLine`: both apps show one name. */
    @Test
    fun `the names of iPhone's test`() {
        val names = mapOf(
            "Bob\nMarley" to "Bob Marley",
            "\u202EBob\u2069\u200B" to "Bob",
            "Ada 👩‍💻" to "Ada 👩‍💻",
            "می\u200Cخواهم" to "می\u200Cخواهم",
            "\u200D\u200C" to null,
            " \u2066\t " to null,
            "a".repeat(90) to "a".repeat(31) + "…",
        )
        for ((name, shown) in names) assertWithMessage(name.codes()).that(SpiralOneLine.name(name)).isEqualTo(shown)
    }

    @Test
    fun `a name nothing is seen of is none`() {
        for (text in listOf("", " \n", "\u200D", "\u200C\u200D", "\u0301", "\uFE0F", "\uDB40\uDC67\uDB40\uDC7F")) {
            assertWithMessage(text.codes()).that(SpiralOneLine.name(text)).isNull()
        }
    }

    @Test
    fun `a name has at most 32 characters, as a person counts them, and a note any number`() {
        assertWithMessage("32").that(SpiralOneLine.name("O".repeat(32))).isEqualTo("O".repeat(32))
        assertWithMessage("33").that(SpiralOneLine.name("O".repeat(33))).isEqualTo("O".repeat(31) + "…")
        assertWithMessage("accents").that(SpiralOneLine.name("e\u0301".repeat(33))).isEqualTo("e\u0301".repeat(31) + "…")
        assertWithMessage("a note").that(SpiralOneLine.of("O".repeat(500))).isEqualTo("O".repeat(500))
    }

    private fun String.codes() = codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }
}
