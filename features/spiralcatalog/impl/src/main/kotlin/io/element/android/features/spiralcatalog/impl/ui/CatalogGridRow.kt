/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.Dp
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import kotlinx.collections.immutable.ImmutableList

/** A chip's shelf or a search's finds: two columns of cards (iOS `InteractivePostCatalogGrid`). */
@Composable
fun CatalogGridRow(
    items: ImmutableList<SpiralCatalogItem>,
    side: Dp,
    onOpen: (SpiralCatalogItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(CatalogCardMetrics.spacing),
        modifier = modifier.padding(horizontal = CatalogCardMetrics.screenMargin),
    ) {
        items.forEach { item -> CatalogTemplateCell(item = item, side = side, onClick = { onOpen(item) }) }
    }
}
