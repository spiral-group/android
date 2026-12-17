/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.spiral.screenshot

import androidx.compose.ui.unit.fontscaling.FontScaleConverterFactory
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class FontScalesTest {
    @Test
    fun `a scale converts the same whatever scale was asked for before it`() {
        FontScales.reset()
        val alone = FontScaleConverterFactory.forScale(2.6f)!!.convertSpToDp(16f)
        FontScales.reset()
        FontScaleConverterFactory.forScale(4f)
        val afterFour = FontScaleConverterFactory.forScale(2.6f)!!.convertSpToDp(16f)
        // Without a reset between them, 2.6 is interpolated between 2.0 and the 4.0 left behind.
        assertThat(afterFour).isNotEqualTo(alone)

        FontScales.reset()
        FontScaleConverterFactory.forScale(4f)
        FontScales.reset()
        assertThat(FontScaleConverterFactory.forScale(2.6f)!!.convertSpToDp(16f)).isEqualTo(alone)
        assertThat(FontScales.keys()).contains(260)
        FontScales.reset()
        assertThat(FontScales.keys()).isEqualTo(FontScales.builtInKeys)
    }

    @Test
    fun `a built-in table Compose adds or removes fails loudly`() {
        FontScales.checkBuiltIn(listOf(115, 130, 150, 180, 200))
        for (keys in listOf(listOf(115, 130, 150, 180, 200, 250), listOf(115, 130, 150, 200), listOf(100, 115, 130, 150, 180, 200))) {
            val failure = assertThrows(IllegalStateException::class.java) { FontScales.checkBuiltIn(keys) }
            assertThat(failure).hasMessageThat().endsWith("update FontScales.builtInKeys")
        }
    }
}
