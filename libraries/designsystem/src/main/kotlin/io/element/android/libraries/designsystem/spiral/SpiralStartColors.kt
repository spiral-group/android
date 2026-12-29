/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import android.app.UiModeManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.getSystemService
import io.element.android.compound.theme.ElementTheme

/** The start screen's blue and the ink of its white button: iOS's colours, the same four ways. The cold start's splash draws it too. */
@Immutable
data class SpiralStartColors(
    private val top: Color,
    private val bottom: Color,
    val ink: Color,
) {
    val background: Brush = Brush.verticalGradient(listOf(top, bottom))
    val text: Color = Color.White // raw: white on the blue, which no token has
    val whiteButton: Color = Color.White // raw: white on the blue, which no token has
    val secondaryText: Color = Color.White.copy(alpha = 0.9f) // raw: white on the blue, which no token has
    val faintBar: Color = Color.White.copy(alpha = 0.32f) // raw: white on the blue, which no token has
    val frostedButton: Color = Color.White.copy(alpha = 0.2f) // raw: white on the blue, which no token has

    /** Under what is said of an invitation: the blue's own deep end, as white over the blue left white words at about 3:1 in light. */
    val banner: Color = bottom
    val bannerBorder: Color = Color.White.copy(alpha = 0.22f) // raw: white on the blue, which no token has

    companion object {
        fun of(isLight: Boolean, isHighContrast: Boolean) = when {
            isLight && isHighContrast -> lightHighContrast
            isLight -> light
            isHighContrast -> darkHighContrast
            else -> dark
        }

        private val light = SpiralStartColors(
            top = Color(0xFF6C9BF4), // raw: iOS's onboarding blue
            bottom = Color(0xFF2E62DE), // raw: iOS's onboarding blue
            ink = Color(0xFF2E62DE), // raw: iOS's onboarding blue
        )
        private val lightHighContrast = SpiralStartColors(
            top = Color(0xFF2E62DE), // raw: iOS's onboarding blue
            bottom = Color(0xFF214FBF), // raw: iOS's onboarding blue
            ink = Color(0xFF1F4CB8), // raw: iOS's onboarding blue
        )
        private val dark = SpiralStartColors(
            top = Color(0xFF2F57B8), // raw: iOS's onboarding blue
            bottom = Color(0xFF112A6E), // raw: iOS's onboarding blue
            ink = Color(0xFF2E62DE), // raw: iOS's onboarding blue
        )
        private val darkHighContrast = SpiralStartColors(
            top = Color(0xFF1F449E), // raw: iOS's onboarding blue
            bottom = Color(0xFF0B1F55), // raw: iOS's onboarding blue
            ink = Color(0xFF1F4CB8), // raw: iOS's onboarding blue
        )
    }
}

@Composable
fun spiralStartColors(): SpiralStartColors {
    val isLight = ElementTheme.isLightTheme
    val context = LocalContext.current
    return remember(isLight, context) {
        val contrast = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            context.getSystemService<UiModeManager>()?.contrast ?: 0f
        } else {
            0f
        }
        SpiralStartColors.of(isLight = isLight, isHighContrast = contrast >= HIGH_CONTRAST)
    }
}

/** Of the system's scale, medium. */
private const val HIGH_CONTRAST = 0.5f
