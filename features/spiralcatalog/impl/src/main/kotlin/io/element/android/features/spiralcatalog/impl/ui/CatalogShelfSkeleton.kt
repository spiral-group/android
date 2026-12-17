/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.theme.components.Text

/** A shelf's place while the catalogue loads: the same header and card sizes, so nothing moves when it comes (I7 row 4). */
@Composable
fun CatalogShelfSkeleton(side: Dp, cards: Int, modifier: Modifier = Modifier) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = CatalogCardMetrics.screenMargin)) {
            Box(
                Modifier
                    .width(120.dp)
                    .height(18.dp)
                    .background(ElementTheme.colors.bgSubtleSecondary, SkeletonLine)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(CatalogCardMetrics.spacing),
            modifier = Modifier.padding(start = CatalogCardMetrics.screenMargin, top = 4.dp, bottom = 4.dp),
        ) {
            repeat(cards) { CatalogCellSkeleton(side) }
        }
    }
}

private val SkeletonLine = RoundedCornerShape(SpiralRadius.thumbnail)

@Composable
private fun CatalogCellSkeleton(side: Dp) {
    val shape = RoundedCornerShape(SpiralRadius.bubble)
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .width(side)
            .background(ElementTheme.spiralColors.chatBackgroundSurface, shape)
            .padding(CatalogCardMetrics.stillInset)
            .padding(bottom = 4.dp),
    ) {
        Box(
            Modifier
                .size(side - CatalogCardMetrics.stillInset * 2)
                .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(CatalogCardMetrics.stillRadius))
        )
        // The text's two and two lines, as tall as the card's, drawn blank
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 6.dp)) {
            val titleLines = if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) 4 else 2
            Text(text = "", style = ElementTheme.typography.fontBodyMdMedium, minLines = titleLines)
            Text(text = "", style = ElementTheme.typography.fontBodySmRegular, minLines = 2)
        }
    }
}
