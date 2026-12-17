/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text

/** The message sheet's measures, from board «D · Шторка» (A15 § 9.1). */
internal object SpiralActionSheet {
    /** The sender row's side padding, and its avatar's gap to the name. */
    val SENDER_SIDE_PADDING = 20.dp
    val SENDER_AVATAR_GAP = 12.dp

    /** The reactions: each a 50 dp target with a 25 sp emoji, the row padded 10 × 16. */
    val REACTION_TARGET = 50.dp
    const val REACTION_EMOJI_SP = 25
    val REACTIONS_VERTICAL_PADDING = 10.dp
    val REACTIONS_HORIZONTAL_PADDING = 16.dp

    /** An action row is 54 high, its icon 24 at 22, its text 17 sp at 68. */
    val ACTION_ROW_HEIGHT = 54.dp
    val ACTION_ICON_START = 22.dp
    val ACTION_ICON_SIZE = 24.dp
    val ACTION_TEXT_START = 68.dp
    val ACTION_TEXT_SIZE = 17.sp
}

/** One action of the message sheet; a destructive one is red. It grows with large text rather than clipping it. */
@Composable
internal fun SpiralActionRow(
    action: TimelineItemAction,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textColor = if (action.destructive) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary
    val iconColor = if (action.destructive) ElementTheme.colors.iconCriticalPrimary else ElementTheme.colors.iconSecondary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = SpiralActionSheet.ACTION_ROW_HEIGHT)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = SpiralActionSheet.ACTION_ICON_START, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(action.icon),
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(SpiralActionSheet.ACTION_ICON_SIZE),
        )
        Spacer(Modifier.width(SpiralActionSheet.ACTION_TEXT_START - SpiralActionSheet.ACTION_ICON_START - SpiralActionSheet.ACTION_ICON_SIZE))
        Text(
            text = stringResource(action.titleRes),
            style = ElementTheme.typography.fontBodyLgRegular.copy(fontSize = SpiralActionSheet.ACTION_TEXT_SIZE),
            color = textColor,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    }
}
