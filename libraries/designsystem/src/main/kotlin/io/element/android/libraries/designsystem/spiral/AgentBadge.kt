/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.spiral.generated.SpiralAvatarSize
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementThemedPreview
import io.element.android.libraries.designsystem.utils.CommonDrawables
import kotlin.math.roundToInt

private const val BADGE_SHARE = 0.34f
private const val PEEK_SHARE = 0.66f

/** Under this size the glyph cannot be read. */
private val smallestAvatar = SpiralAvatarSize.xSmall

internal fun agentBadgeSize(avatarSize: Dp): Dp = (avatarSize.value * BADGE_SHARE).roundToInt().coerceIn(13, 24).dp

/**
 * Tells an agent with a picture of its own from a person (decisions 357, 393): a tiny copy of its Peek avatar on the bottom end corner,
 * in the surface's ring. Never on the Peek itself, which says it already, and drawn whether or not the picture is there yet.
 *
 * @param id whose the avatar is. An agent's has its colour, and nobody else has the badge.
 * @param avatarSize the diameter of the avatar.
 */
@Composable
internal fun Modifier.agentBadge(
    id: String,
    avatarSize: Dp,
): Modifier {
    if (avatarSize < smallestAvatar || !id.isAgentId()) return this
    val peek = painterResource(SpiralIcons.peek)
    val surface = ElementTheme.colors.bgCanvasDefault
    val fill = AgentAvatarPalette.gradient(id, isLight = ElementTheme.isLightTheme).solid
    return drawWithContent {
        drawContent()
        val badgeSize = agentBadgeSize(avatarSize)
        val side = badgeSize.toPx()
        val fromCorner = avatarCornerInset(avatarSize, markSize = badgeSize).toPx() + side / 2
        val center = Offset(
            x = if (layoutDirection == LayoutDirection.Ltr) size.width - fromCorner else fromCorner,
            y = size.height - fromCorner,
        )
        drawCircle(color = surface, radius = side / 2 + markRingWidth(badgeSize).toPx(), center = center)
        drawCircle(color = fill, radius = side / 2, center = center)
        val glyph = side * PEEK_SHARE
        translate(left = center.x - glyph / 2, top = center.y - glyph / 2) {
            with(peek) {
                draw(size = Size(glyph, glyph), colorFilter = ColorFilter.tint(Color.White)) // raw: white on every agent's colour
            }
        }
    }
}

@Preview
@Composable
internal fun AgentBadgePreview() = ElementThemedPreview(
    drawableFallbackForImages = CommonDrawables.sample_avatar,
) {
    Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val sizes = listOf(AvatarSize.InviteSender, AvatarSize.TimelineThreadLatestEventSender, AvatarSize.TimelineSender, AvatarSize.RoomListItem)
        sizes.forEach { size ->
            Avatar(
                avatarData = AvatarData(id = "@assistant-olena:server", name = "Olena", url = "url", size = size),
                avatarType = AvatarType.User,
            )
        }
    }
}
