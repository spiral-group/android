/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** WCAG's floors on the pill of the controls and of an assistant: 4.5:1 for words (1.4.3), 3:1 for a mark (1.4.11). */
class CallColorsTest {
    @Test
    fun `the words on a control read in both looks`() {
        for (colors in LOOKS) {
            assertThat(contrast(colors.ink, colors.control)).isAtLeast(4.5f)
            assertThat(contrast(colors.secondaryInk, colors.control)).isAtLeast(4.5f)
        }
    }

    @Test
    fun `the mark of what failed is seen on a control in both looks`() {
        for (colors in LOOKS) assertThat(contrast(colors.critical, colors.control)).isAtLeast(3f)
    }

    private fun contrast(one: Color, other: Color): Float {
        val (darker, lighter) = listOf(one.luminance(), other.luminance()).sorted()
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}

private val LOOKS = listOf(CallColors.light, CallColors.dark)
