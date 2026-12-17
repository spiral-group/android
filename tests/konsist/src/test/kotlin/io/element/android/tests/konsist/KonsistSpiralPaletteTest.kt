/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertFalse
import org.junit.Test

class KonsistSpiralPaletteTest {
    // By import, by a star import or by the qualified name, the high-contrast ones too
    private val elementPalette = Regex(
        """io\.element\.android\.compound\.tokens\.generated\.(\*|compoundColors\w+|internal\.(\*|\w*ColorTokens))"""
    )

    // Compound's own previews of its high-contrast tokens, which the app never selects
    private val highContrastPreviews = setOf("MaterialThemeColors", "SemanticColorsPreview")

    /** An upstream sync can bring a new use of Element's palette; it needs Spiral's (tools/spiral/README.md). */
    @Test
    fun `no code reads Element's palette`() {
        Konsist
            .scopeFromProduction()
            .files
            .filter { it.path.contains("/tokens/generated/").not() }
            .filter { it.name !in highContrastPreviews }
            .assertFalse { elementPalette.containsMatchIn(it.text) }
    }

    @Test
    fun `the previews read Element's palette only in high contrast`() {
        Konsist
            .scopeFromProduction()
            .files
            .filter { it.name in highContrastPreviews }
            .assertFalse { file ->
                elementPalette.findAll(file.text).any { it.value.contains("compoundColorsHc").not() }
            }
    }
}
