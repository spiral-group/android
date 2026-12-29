/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.compound.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.tokens.spiral.generated.spiralColorsDark
import io.element.android.compound.tokens.spiral.generated.spiralColorsLight
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsDark
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsLight
import org.junit.Rule
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/** What a bubble's content is drawn with under each ink (decision 300a, W3 § 6.1). */
class BubbleInkTest {
    @get:Rule val expect: Expect = Expect.create()

    private val themes = listOf(
        "light" to bubbleInkColors(spiralCompoundColorsLight, spiralColorsLight.ownBubble),
        "dark" to bubbleInkColors(spiralCompoundColorsDark, spiralColorsDark.ownBubble),
    )
    private val bases = mapOf("light" to spiralCompoundColorsLight, "dark" to spiralCompoundColorsDark)
    private val fills = mapOf("light" to spiralColorsLight.ownBubble, "dark" to spiralColorsDark.ownBubble)

    @Test
    fun `on the own blue every text and icon reads at least 4,5 to 1`() {
        for ((theme, inks) in themes) {
            val solid = inks.solid
            val fill = fills.getValue(theme)
            for ((role, color) in listOf(
                "textPrimary" to solid.textPrimary,
                "textSecondary" to solid.textSecondary,
                "textLinkExternal" to solid.textLinkExternal,
                "textActionAccent" to solid.textActionAccent,
                "iconPrimary" to solid.iconPrimary,
                "iconSecondary" to solid.iconSecondary,
                "iconTertiary" to solid.iconTertiary,
            )) {
                expect.withMessage("$theme $role").that(contrast(color, fill)).isAtLeast(4.5)
            }
            // What is pressed is white with the blue in it
            expect.withMessage("$theme on solid").that(solid.textOnSolidPrimary).isEqualTo(fill)
            expect.withMessage("$theme strong fill").that(solid.bgActionPrimaryRest).isEqualTo(solid.textPrimary)
            // A poll answer's radio button: its ring and its dot, white as the poll's icons were (v26.12.3)
            expect.withMessage("$theme radio ring").that(solid.borderInteractivePrimary).isEqualTo(solid.textPrimary)
            expect.withMessage("$theme radio dot").that(solid.bgAccentRest).isEqualTo(solid.textPrimary)
            // A multiple choice answer's checked box is that white too; its tick (Checkbox's checkmark) is the blue on it
            expect.withMessage("$theme tick on the checked box").that(contrast(solid.textOnSolidPrimary, solid.bgAccentRest)).isAtLeast(3.0)
        }
    }

    @Test
    fun `a darkened block on the blue keeps white text above 4,5 to 1`() {
        for ((theme, inks) in themes) {
            val block = inks.solid.bgCanvasDefault.compositeOver(fills.getValue(theme))
            expect.withMessage(theme).that(contrast(inks.solid.textPrimary, block)).isAtLeast(4.5)
        }
    }

    @Test
    fun `red keeps its colour, and a critical mark is the solid red on a white disc reading 3 to 1`() {
        for ((theme, inks) in themes) {
            val base = bases.getValue(theme)
            expect.withMessage(theme).that(inks.solid.textCriticalPrimary).isEqualTo(base.textCriticalPrimary)
            expect.withMessage(theme).that(inks.solid.iconCriticalPrimary).isEqualTo(base.iconCriticalPrimary)
            // What SpiralSendInfo and SpiralBlockedMediaCard draw on the own bubble: the disc is the ink's text colour, white; the icon's red would read 2.82:1
            // on it in dark
            val mark = inks.criticalMark
            expect.withMessage("$theme disc").that(mark.disc).isEqualTo(Color.White)
            expect.withMessage("$theme mark on the disc").that(contrast(mark.tint, mark.disc)).isAtLeast(3.0)
        }
    }

    @Test
    fun `hollow is grey text with nothing else changed, and an incoming bubble on the picture greys the canvas colour`() {
        for ((theme, inks) in themes) {
            val base = bases.getValue(theme)
            assertThat(inks.hollow).isEqualTo(base.copy(textPrimary = base.textSecondary))
            assertThat(inks.onChatSurface).isEqualTo(base.copy(bgCanvasDefault = base.bgSubtleSecondary))
            // A file's badge on the white chat surface stays visible
            val surface = if (theme == "light") spiralColorsLight.chatBackgroundSurface else spiralColorsDark.chatBackgroundSurface
            expect.withMessage(theme).that(inks.onChatSurface.bgCanvasDefault).isNotEqualTo(surface)
        }
    }

    private fun Color.compositeOver(background: Color): Color {
        val a = alpha
        return Color(red * a + background.red * (1 - a), green * a + background.green * (1 - a), blue * a + background.blue * (1 - a))
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}
