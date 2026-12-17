/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertFalse
import org.junit.Test

class KonsistSpiralInverseFillTest {
    private val onSolid = Regex("""colors\.(iconOnSolidPrimary|textOnSolidPrimary)\b""")

    // A fill drawn in a foreground colour: Element puts its on-solid colour (the canvas there) over it, Spiral's is white
    private val inverseFill = Regex(
        """(background\(|[cC]ontainerColor\s*=|thumbColor\s*=|drawCircle\(|drawRect\()[^\n]*""" +
            """colors\.(iconPrimary|iconSecondary|iconTertiary|bgBadgePrimary|textPrimary|textSecondary)\b"""
    )

    /**
     * Spiral's on-solid colours are white in both themes, for the brand's orange; on a foreground-coloured fill they vanish in dark
     * (the media viewer's play button and seek thumb, a mention pill: SpiralInverseFill.kt). Such a fill takes onInverseFill. An
     * upstream sync can bring a new pair: within 40 lines of such a fill, no on-solid colour.
     */
    @Test
    fun `no on-solid colour sits near a foreground-coloured fill`() {
        Konsist
            .scopeFromProduction()
            .files
            .assertFalse { file ->
                val lines = file.text.lines()
                val fills = lines.indices.filter { inverseFill.containsMatchIn(lines[it]) }
                lines.indices.any { i -> onSolid.containsMatchIn(lines[i]) && fills.any { kotlin.math.abs(it - i) <= 40 } }
            }
    }
}
