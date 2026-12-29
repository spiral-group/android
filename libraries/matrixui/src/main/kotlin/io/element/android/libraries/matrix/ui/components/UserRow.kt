/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.spiral.PresenceDot
import io.element.android.libraries.designsystem.theme.components.Text

@Composable
internal fun UserRow(
    avatarData: AvatarData,
    name: AnnotatedString,
    subtext: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    verticalSpaceWidth: Dp = 12.dp,
    trailingContent: @Composable (() -> Unit)? = null,
) {
    UserRow(
        avatarData = avatarData,
        nameContent = {
            Text(
                modifier = Modifier.clipToBounds(),
                text = name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (enabled) ElementTheme.colors.textPrimary else ElementTheme.colors.textDisabled,
                style = ElementTheme.typography.fontBodyLgRegular.forMatrixIdIfOne(name.text), // AGENT-PLATFORM: a name that is an ID, left to right
            )
        },
        subtext = subtext,
        modifier = modifier,
        enabled = enabled,
        verticalSpaceWidth = verticalSpaceWidth,
        trailingContent = trailingContent,
    )
}

@Composable
internal fun UserRow(
    avatarData: AvatarData,
    nameContent: @Composable () -> Unit,
    subtext: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    verticalSpaceWidth: Dp = 12.dp,
    trailingContent: @Composable (() -> Unit)? = null,
    isOnline: Boolean = false, // AGENT-PLATFORM: the green dot, and the subtext (the presence line) in the accent colour (W10 § 7.2)
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // AGENT-PLATFORM: the presence dot on the avatar's corner
        Box {
            Avatar(
                avatarData = avatarData,
                avatarType = AvatarType.User,
            )
            if (isOnline) PresenceDot(avatarSize = avatarData.size.dp, modifier = Modifier.align(Alignment.BottomEnd)) // AGENT-PLATFORM
        }
        Spacer(modifier = Modifier.width(verticalSpaceWidth))
        Column(
            modifier = Modifier.weight(1f),
        ) {
            // Name
            nameContent()
            // Id
            if (subtext != null) {
                Text(
                    text = subtext,
                    color = when {
                        !enabled -> ElementTheme.colors.textDisabled
                        isOnline -> ElementTheme.colors.textActionAccent // AGENT-PLATFORM: «online», as iOS's member rows
                        else -> ElementTheme.colors.textSecondary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // AGENT-PLATFORM: a Matrix ID reads left to right on an RTL screen; any other subtext keeps the screen's way
                    style = ElementTheme.typography.fontBodySmRegular.forMatrixIdIfOne(subtext),
                )
            }
        }
        trailingContent?.invoke()
    }
}
