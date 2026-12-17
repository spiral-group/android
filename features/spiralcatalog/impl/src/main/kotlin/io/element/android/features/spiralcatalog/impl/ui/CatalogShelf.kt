/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogSection
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * One shelf (iOS `InteractivePostCatalogShelf`): its title and «All N ›», which picks its chip, stacked at large sizes; then its cards in
 * a row that snaps to a card, two and a cut third on screen.
 */
@Composable
fun CatalogShelf(
    section: SpiralCatalogSection,
    side: Dp,
    onShowAll: () -> Unit,
    onOpen: (SpiralCatalogItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = modifier.fillMaxWidth()) {
        val header = @Composable {
            Text(
                text = section.title,
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
        }
        val all = @Composable { AllButton(count = section.items.size, sectionTitle = section.title, onClick = onShowAll) }
        val margin = Modifier.padding(horizontal = CatalogCardMetrics.screenMargin)
        if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = margin) {
                header()
                all()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = margin.fillMaxWidth()) {
                Box(Modifier.weight(1f)) { header() }
                all()
            }
        }
        val listState = rememberLazyListState()
        LazyRow(
            state = listState,
            flingBehavior = rememberSnapFlingBehavior(listState),
            horizontalArrangement = Arrangement.spacedBy(CatalogCardMetrics.spacing),
            contentPadding = PaddingValues(horizontal = CatalogCardMetrics.screenMargin, vertical = 4.dp),
        ) {
            items(section.items, key = { it.id }) { item -> CatalogTemplateCell(item = item, side = side, onClick = { onOpen(item) }) }
        }
    }
}

/** «All N ›» on a chip: the shelf's own chip, whose grid holds all of it. */
@Composable
private fun AllButton(count: Int, sectionTitle: String, onClick: () -> Unit) {
    val label = stringResource(SpiralStrings.a11y_interactive_catalog_all, count, sectionTitle)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                onClick {
                    onClick()
                    true
                }
            }
            .padding(horizontal = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .background(ElementTheme.spiralColors.chatBackgroundSurface, CircleShape)
                .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Text(
                text = stringResource(SpiralStrings.screen_interactive_catalog_all_count, count),
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textActionAccent,
            )
            CatalogChevron(tint = ElementTheme.colors.textActionAccent, size = 18.dp)
        }
    }
}
