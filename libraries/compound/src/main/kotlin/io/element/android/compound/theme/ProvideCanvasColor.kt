/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.compound.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/**
 * A part that paints itself with the canvas colour (upstream's quote) paints [color] instead under this, so that a bubble's quote takes
 * the bubble's translucent block rather than a white one.
 */
@Composable
fun ProvideCanvasColor(color: Color, content: @Composable () -> Unit) {
    val base = LocalCompoundColors.current
    val colors = remember(base, color) { base.copy(bgCanvasDefault = color) }
    CompositionLocalProvider(LocalCompoundColors provides colors, content = content)
}
