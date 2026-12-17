/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.tokens.spiral.generated.SpiralRadius

/** The catalogue's card metrics (iOS `InteractivePostCatalogCardMetrics`). */
object CatalogCardMetrics {
    val spacing = 12.dp

    /** The still's inset inside its bubble, and the corners that keep it concentric. */
    val stillInset = 6.dp
    val stillRadius = SpiralRadius.bubble - stillInset
    val screenMargin = 16.dp
    private val widestShelfCard = 170.dp

    /** A shelf shows two cards and a cut third: a thumb knows there is more. */
    private const val CARDS_PER_SHELF = 2.35f

    fun shelfSide(width: Dp): Dp = minOf(widestShelfCard, ((width - screenMargin - spacing * 2) / CARDS_PER_SHELF).floorDp())

    fun gridSide(width: Dp): Dp = ((width - screenMargin * 2 - spacing) / 2).floorDp()

    private fun Dp.floorDp(): Dp = value.toInt().dp
}
