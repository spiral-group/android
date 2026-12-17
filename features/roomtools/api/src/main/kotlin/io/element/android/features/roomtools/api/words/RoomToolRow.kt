/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.api.words

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * One of the person's tools as the chat's tools list draws it (W6 § 11), wherever it shows: its kind's icon, the SDK's row
 * ([io.element.android.libraries.agents.api.tools.RoomToolsRules.ownToolRow]) in words, «Unavailable» at its end when it can't fire here,
 * and a spinner there while a tap on it is being answered.
 */
@Composable
fun RoomToolRow(
    row: ToolRow,
    kind: RoomToolKind?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isOpening: Boolean = false,
) {
    val subtitle = toolSubtitleText(row.subtitle)
    ListItem(
        modifier = modifier,
        leadingContent = ListItemContent.Icon(IconSource.Vector(kindIcon(kind))),
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = when {
            isOpening -> ListItemContent.Custom { CircularProgressIndicator() }
            row.subtitle == ToolRowSubtitle.Unavailable -> trailingText(stringResource(SpiralStrings.screen_agent_capabilities_unavailable))
            else -> null
        },
        enabled = enabled,
        onClick = onClick,
    ) {
        Text(toolLabelText(row.title))
    }
}
