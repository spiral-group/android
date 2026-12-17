/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.compound.theme

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.tokens.generated.SemanticColors
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsDark
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsLight
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** An interactive post's page takes its colours from the theme alone: inside an own bubble the post still reads the theme's ground. */
class ThemeColorsTest {
    private data class Seen(val inked: Color, val theme: Color, val provided: Color, val providedInk: BubbleInk)

    private fun seenIn(ink: BubbleInk, isOnChatSurface: Boolean = false, base: SemanticColors) =
        moleculeFlow(RecompositionMode.Immediate) {
            var seen: Seen? = null
            CompositionLocalProvider(LocalCompoundColors provides base) {
                ProvideBubbleInk(ink, isOnChatSurface) {
                    val inked = ElementTheme.colors.bgSubtleSecondary
                    val theme = ElementTheme.themeColors.bgSubtleSecondary
                    ProvideThemeColors {
                        seen = Seen(inked, theme, ElementTheme.colors.bgSubtleSecondary, LocalBubbleInk.current)
                    }
                }
            }
            seen
        }

    @Test
    fun `inside an own bubble a post reads the theme's ground, not the ink's`() = runTest {
        for (base in listOf(spiralCompoundColorsLight, spiralCompoundColorsDark)) {
            seenIn(BubbleInk.Solid, base = base).test {
                val seen = awaitItem()!!
                // The ink darkens the blue for a chip; a post's page would put the theme's text on it
                assertThat(seen.inked).isNotEqualTo(base.bgSubtleSecondary)
                assertThat(seen.theme).isEqualTo(base.bgSubtleSecondary)
                assertThat(seen.provided).isEqualTo(base.bgSubtleSecondary)
                assertThat(seen.providedInk).isEqualTo(BubbleInk.None)
            }
        }
    }

    @Test
    fun `outside a bubble and on an incoming one the theme's colours are the ones in use`() = runTest {
        seenIn(BubbleInk.None, base = spiralCompoundColorsLight).test {
            val ground = spiralCompoundColorsLight.bgSubtleSecondary
            assertThat(awaitItem()).isEqualTo(Seen(ground, ground, ground, BubbleInk.None))
        }
        seenIn(BubbleInk.None, isOnChatSurface = true, base = spiralCompoundColorsDark).test {
            val seen = awaitItem()!!
            assertThat(seen.theme).isEqualTo(spiralCompoundColorsDark.bgSubtleSecondary)
            assertThat(seen.provided).isEqualTo(spiralCompoundColorsDark.bgSubtleSecondary)
        }
    }
}
