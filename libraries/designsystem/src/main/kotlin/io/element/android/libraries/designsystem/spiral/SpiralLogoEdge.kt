/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** The tile's corner: 26 % of its side, what fits the image's own corner (iOS `AppLogoTile`). */
private const val TILE_CORNER = 0.26f

/**
 * Decision 370's hairline round the tile drawn by the image `spiral_logo`, as iOS's `appLogoEdge(hasShadow: false)`: half a dp, black
 * at 12 % in light and white at 16 % in dark, so the white figure keeps the tile's shape. For a tile at rest only; the cold start's and
 * a wait's tile carry the edge in their image ([SpiralEdgedLogo]).
 */
fun Modifier.spiralLogoHairline(isLightTheme: Boolean): Modifier = drawWithContent {
    drawContent()
    val stroke = 0.5.dp.toPx()
    val inset = stroke / 2
    val side = size.minDimension
    drawRoundRect(
        color = if (isLightTheme) Color.Black.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.16f), // raw: iOS's appLogoEdge, no token
        topLeft = Offset(inset, inset),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius(TILE_CORNER * side - inset),
        style = Stroke(width = stroke),
    )
}
