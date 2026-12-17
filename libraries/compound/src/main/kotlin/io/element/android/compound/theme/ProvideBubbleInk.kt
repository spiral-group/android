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
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/** The ink of the bubble a part is drawn in, for a part whose layout differs on the own blue (a card's disc, say). */
val LocalBubbleInk = staticCompositionLocalOf { BubbleInk.None }

/**
 * The content views of a bubble read `ElementTheme.colors` and `LocalContentColor`; under this they read the ink's, so none of them
 * changes for it. [isOnChatSurface]: an incoming bubble on the room's picture. Only what is inside the bubble is composed under it: never
 * a menu, a sheet or the avatar.
 */
@Composable
fun ProvideBubbleInk(ink: BubbleInk, isOnChatSurface: Boolean = false, content: @Composable () -> Unit) {
    if (ink == BubbleInk.None && !isOnChatSurface) {
        CompositionLocalProvider(LocalBubbleInk provides BubbleInk.None, content = content)
        return
    }
    val base = LocalCompoundColors.current
    val provided = LocalBubbleInkColors.current
    val fill = ElementTheme.spiralColors.ownBubble
    val inks = provided ?: remember(base, fill) { bubbleInkColors(base, fill) }
    val colors = when (ink) {
        BubbleInk.Solid -> inks.solid
        BubbleInk.Hollow -> inks.hollow
        BubbleInk.None -> inks.onChatSurface
    }
    CompositionLocalProvider(
        LocalThemeColors provides (LocalThemeColors.current ?: base),
        LocalCompoundColors provides colors,
        LocalContentColor provides colors.textPrimary,
        LocalBubbleInk provides ink,
        content = content,
    )
}

/**
 * The critical mark ([BubbleInkColors.criticalMark]) for a part drawn on the own blue, under [ProvideBubbleInk] with [BubbleInk.Solid];
 * null under any other ink, where red is drawn as it is, with no disc.
 */
@Composable
@ReadOnlyComposable
fun criticalMarkOnDisc(): CriticalMark? =
    if (LocalBubbleInk.current == BubbleInk.Solid) LocalCompoundColors.current.criticalMarkOfSolidInk() else null
