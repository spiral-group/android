/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** W9 § 9: the fallback card keeps its reason and its button whole at any text size. */
class FallbackLinesTest {
    @Test
    fun `the reason comes first, then the line, then the icon`() {
        // height, line, reason line, button + countdown → lines, reason lines, icon
        val vectors = listOf(
            // A 4:3 card at 100 %: everything at its most
            listOf(255f, 22f, 20f, 48f) to FallbackLines(3, 3, true),
            // A 16:9 card at 200 % with the button: one line each, and the icon just fits
            listOf(191f, 44f, 40f, 48f) to FallbackLines(1, 1, true),
            // Lower: the icon goes before the words do
            listOf(170f, 44f, 40f, 48f) to FallbackLines(1, 1, false),
            listOf(255f, 44f, 40f, 48f) to FallbackLines(1, 2, true),
            // A 1:1 card at 200 % with a countdown, no button
            listOf(340f, 44f, 40f, 46f) to FallbackLines(2, 3, true),
            // Too little for anything: one line each, no icon (the card clips what is left)
            listOf(60f, 44f, 40f, 48f) to FallbackLines(1, 1, false),
        )
        for ((input, expected) in vectors) {
            val (height, line, reason, fixed) = input
            assertWithMessage("$input").that(FallbackLines.of(height, line, reason, fixed)).isEqualTo(expected)
        }
    }

    @Test
    fun `a reason that needs fewer lines leaves the rest to the line, with Retry's 48 dp`() {
        // A 4:3 card at 200 % with Retry: a one-line reason takes one line, and the post's line keeps two
        assertThat(FallbackLines.of(255f, 44f, 40f, 48f, reasonNeeds = 1)).isEqualTo(FallbackLines(2, 1, true))
        // A reason that needs more than there is still gets what the card has
        assertThat(FallbackLines.of(255f, 44f, 40f, 48f, reasonNeeds = 3)).isEqualTo(FallbackLines(1, 2, true))
        // At 100 % nothing is short: three each, whatever the reason needs
        assertThat(FallbackLines.of(255f, 22f, 20f, 48f, reasonNeeds = 1)).isEqualTo(FallbackLines(3, 1, true))
    }
}
