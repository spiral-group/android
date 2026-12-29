/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.designsystem.theme.contrast
import org.junit.Test

class SpiralStartColorsTest {
    @Test
    fun `an invitation's words read on their card, in both themes and with high contrast`() {
        for (isLight in listOf(true, false)) {
            for (isHighContrast in listOf(true, false)) {
                val colors = SpiralStartColors.of(isLight = isLight, isHighContrast = isHighContrast)
                val which = "light: $isLight, high contrast: $isHighContrast"
                assertWithMessage(which).that(colors.banner.alpha).isEqualTo(1f)
                for (words in listOf(colors.text, colors.secondaryText)) {
                    assertWithMessage(which).that(contrast(words, colors.banner)).isAtLeast(4.5)
                }
            }
        }
    }
}
