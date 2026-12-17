/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.features.spiralcatalog.impl.catalogue.CatalogChip
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList

/**
 * The shelf chips, wrapping, «All» first; the chosen one is the screen's one accent (I7 § 1.3). Each chip's 48 dp touch area stays inside
 * the row: the row reaches [ChipTouchReach] above its first chips and below its last, which the screen takes from the gaps around it.
 */
@Composable
fun CatalogChips(
    chips: ImmutableList<CatalogChip>,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        // 8 dp between the chips as drawn: each one's touch area reaches ChipTouchReach above and below it, into the gap
        verticalArrangement = Arrangement.spacedBy(8.dp - ChipTouchReach * 2),
        modifier = modifier,
    ) {
        Chip(stringResource(SpiralStrings.screen_interactive_catalog_all_sections), isSelected = selected == null) { onSelect(null) }
        chips.forEach { chip -> Chip(chip.title, isSelected = selected == chip.sectionId) { onSelect(chip.sectionId) } }
    }
}

/** A chip as iOS draws it, 36 dp tall, whose touch area is 48 dp: [ChipTouchReach] more above and below, where its ripple doesn't show. */
@Composable
private fun Chip(title: String, isSelected: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .clickable(interactionSource = interactionSource, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { selected = isSelected }
            .padding(vertical = ChipTouchReach),
    ) {
        ChipFace(title, isSelected, interactionSource)
    }
}

@Composable
private fun ChipFace(title: String, isSelected: Boolean, interactionSource: MutableInteractionSource) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(18.dp)) // raw: a chip's corners, iOS's 18 pt, round on one line and soft when its words wrap
            .background(if (isSelected) ElementTheme.colors.bgAccentRest else ElementTheme.spiralColors.chatBackgroundSurface)
            .indication(interactionSource, ripple())
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            text = title,
            style = ElementTheme.typography.fontBodyMdMedium,
            color = if (isSelected) ElementTheme.colors.textOnSolidPrimary else ElementTheme.colors.textPrimary,
        )
    }
}

/** What a chip's touch area adds above and below it, to 48 dp. */
val ChipTouchReach = 6.dp
