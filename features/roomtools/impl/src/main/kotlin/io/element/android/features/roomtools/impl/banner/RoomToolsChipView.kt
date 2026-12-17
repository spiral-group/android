/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.roomtools.api.RoomToolsBannerState
import io.element.android.features.roomtools.api.words.kindIcon
import io.element.android.features.roomtools.api.words.toolLabelText
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * Beside a pinned message (W6 § 6.4): the tool's icon, and the count when there are more. A tool is a disclosure, so TalkBack says all their
 * titles, and the tap is Manage.
 */
@Composable
fun RoomToolsChipView(state: RoomToolsBannerState, onManage: () -> Unit, modifier: Modifier = Modifier) {
    val selected = state.selected ?: return
    val titles = state.items.map { toolLabelText(it.tool.label) }.joinToString(", ")
    val description = stringResource(SpiralStrings.screen_room_tools_banner_indicator_tools_description, state.items.size.toString()) + ": " + titles
    val manage = stringResource(SpiralStrings.action_manage)
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .background(ElementTheme.colors.bgSubtleSecondary, CircleShape)
            .clickable(onClick = onManage)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick(label = manage) {
                    onManage()
                    true
                }
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(modifier = Modifier.size(16.dp), imageVector = kindIcon(selected.tool.label.kind), contentDescription = null)
        if (state.items.size > 1) Text(text = state.items.size.toString(), style = ElementTheme.typography.fontBodySmMedium, maxLines = 1)
    }
}
