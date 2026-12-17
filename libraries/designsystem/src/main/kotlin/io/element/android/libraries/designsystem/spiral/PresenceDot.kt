/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The green dot of someone who is online, on the bottom end corner of a round avatar of [avatarSize]. Its absence says "we do not know",
 * never "offline". It is for the eyes only: the row says "online".
 *
 * @param avatarSize the diameter of the avatar, which the dot scales with.
 * @param modifier to align it to the bottom end of the avatar's box.
 * @param ringColor the colour behind the avatar, of the ring that parts the dot from the picture.
 */
@Composable
fun PresenceDot(
    avatarSize: Dp,
    modifier: Modifier = Modifier,
    ringColor: Color = ElementTheme.colors.bgCanvasDefault,
) {
    val diameter = (avatarSize.value * PRESENCE_SHARE).roundToInt().coerceIn(8, 18).dp
    val inset = avatarCornerInset(avatarSize, markSize = diameter)
    Box(
        modifier = modifier
            .offset(x = -inset, y = -inset)
            .size(diameter)
            .background(ringColor, CircleShape)
            .padding(markRingWidth(diameter))
            .background(ElementTheme.colors.iconSuccessPrimary, CircleShape),
    )
}

private const val PRESENCE_SHARE = 0.28f

/** How far in from the corner a mark sits, so that its centre lies where the round avatar crosses the diagonal. */
internal fun avatarCornerInset(avatarSize: Dp, markSize: Dp): Dp = avatarSize * ((1 - 1 / sqrt(2f)) / 2) - markSize / 2

/** The width of the surface's ring round a mark on an avatar. */
internal fun markRingWidth(markSize: Dp): Dp = maxOf(1.5f, ceil(markSize.value * 0.18f) / 2).dp

@PreviewsDayNight
@Composable
internal fun PresenceDotPreview() = ElementPreview {
    Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        listOf(AvatarSize.TimelineSender, AvatarSize.RoomListItem, AvatarSize.UserHeader).forEach { size ->
            Box(
                modifier = Modifier
                    .size(size.dp)
                    .background(ElementTheme.colors.bgSubtleSecondary, CircleShape),
            ) {
                PresenceDot(avatarSize = size.dp, modifier = Modifier.align(Alignment.BottomEnd))
            }
        }
    }
}
