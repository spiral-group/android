/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import org.junit.Rule
import org.junit.Test

class GeneratingMarkersTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `a later message of its sender drops it`() {
        // "a" and "b" senders, "!" a marker, "." a card, a tile or a fold.
        val expected = mapOf(
            "a! a" to "0",
            "a! a!" to "0",
            "a! a! a" to "0 1",
            "a! b! a" to "0",
            "a! b! b a" to "0 1",
        ) + listOf("", "a!", "a! b", "a! a.", "a a!", "a! b a.").associateWith { "" }
        for ((notation, obsolete) in expected) {
            val rows = notation.split(' ').filter { it.isNotEmpty() }.mapIndexed { index, row ->
                GeneratingMarkers.Row("$index", senderId = row.take(1), isMessage = row.length == 1, isGenerating = row.endsWith('!'))
            }
            expect.withMessage(notation).that(GeneratingMarkers.obsolete(rows).sorted().joinToString(" ")).isEqualTo(obsolete)
        }
    }
}
