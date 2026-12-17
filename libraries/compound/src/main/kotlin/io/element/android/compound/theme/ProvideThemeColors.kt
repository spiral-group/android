/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.compound.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import io.element.android.compound.tokens.generated.SemanticColors

/** The theme's colours where a bubble's ink replaced them; none outside a bubble, where `ElementTheme.colors` are the theme's. */
@Suppress("CompositionLocalAllowlist") // Set only beside the ink that replaces the theme's colours, read only by themeColors
internal val LocalThemeColors = staticCompositionLocalOf<SemanticColors?> { null }

/**
 * The theme's own colours, never a bubble's ink: for what is drawn as the theme draws it whatever bubble it is in, such as an
 * interactive post, whose page takes its colours from the theme alone (iOS `SpiralAppPostFrame` draws it on `.compound` colours).
 */
val ElementTheme.themeColors: SemanticColors
    @Composable
    @ReadOnlyComposable
    get() = LocalThemeColors.current ?: LocalCompoundColors.current

/** [content] in the theme's own colours ([themeColors]), with no ink, inside a bubble or not. */
@Composable
fun ProvideThemeColors(content: @Composable () -> Unit) {
    val theme = ElementTheme.themeColors
    CompositionLocalProvider(
        LocalCompoundColors provides theme,
        LocalContentColor provides theme.textPrimary,
        LocalBubbleInk provides BubbleInk.None,
        content = content,
    )
}
