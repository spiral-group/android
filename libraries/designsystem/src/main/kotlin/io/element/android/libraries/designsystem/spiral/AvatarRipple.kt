/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Shape
import io.element.android.libraries.designsystem.components.avatar.AvatarSize

/** The ripple of an avatar that is tapped: round without a clip, which would cut an agent's badge and the corners of a group.
 * Its focus ring follows [shape], the avatar's own (`avatarShape`): round for a person, a rounded square for a group. */
@Composable
fun avatarRipple(size: AvatarSize, shape: Shape = CircleShape): IndicationNodeFactory = remember(size, shape) {
    ripple(bounded = false, radius = size.dp / 2, focusRingShape = shape)
}
