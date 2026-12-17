/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.components.avatar.internal

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.spiral.SpiralPlaceholderAvatar // AGENT-PLATFORM

@Composable
internal fun InitialLetterAvatar(
    avatarData: AvatarData,
    avatarShape: Shape,
    forcedAvatarSize: Dp?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    // AGENT-PLATFORM: one monogram for people and rooms, the Peek for agents
    SpiralPlaceholderAvatar(
        avatarData = avatarData,
        size = forcedAvatarSize ?: avatarData.size.dp,
        shape = avatarShape,
        contentDescription = contentDescription,
        modifier = modifier,
    )
}
