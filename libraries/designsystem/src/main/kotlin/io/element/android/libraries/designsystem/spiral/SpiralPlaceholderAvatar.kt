/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.spiral.generated.SpiralAvatarSize
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.toSp
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.collections.immutable.persistentListOf

private const val LETTER_SHARE = 0.5625f
private const val PEEK_SHARE = 0.56f

/**
 * An avatar without a picture: one neutral monogram for every person and room (decision 328), and for an agent the Peek in white on the
 * agent's own colour (389, 390), which says that it is one.
 */
@Composable
internal fun SpiralPlaceholderAvatar(
    avatarData: AvatarData,
    size: Dp,
    shape: Shape,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val agentId = avatarData.id.takeIf { it.isAgentId() }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(if (agentId == null) monogramBrush(size) else agentBrush(agentId))
            .clearAndSetSemantics {
                contentDescription?.let { this.contentDescription = it }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (agentId == null) {
            val letterSize = (size * LETTER_SHARE).toSp()
            Text(
                text = avatarData.initialLetter,
                style = ElementTheme.typography.fontHeadingMdBold.copy(
                    fontSize = letterSize,
                    lineHeight = letterSize,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.sp,
                ),
                color = Color.White, // raw: white in both themes
                maxLines = 1,
                softWrap = false,
            )
        } else {
            Icon(
                modifier = Modifier.size(size * PEEK_SHARE),
                painter = painterResource(SpiralIcons.peek),
                contentDescription = null,
                tint = Color.White, // raw: white in both themes
            )
        }
    }
}

internal fun String.isAgentId(): Boolean = SpiralAgentId.kind(this) != null

/** The letter is small text under 52 dp, and needs the darker stops. */
@Composable
private fun monogramBrush(size: Dp): Brush = with(ElementTheme.spiralColors) {
    Brush.verticalGradient(
        if (size < SpiralAvatarSize.medium) {
            listOf(avatarMonogramSmallTop, avatarMonogramSmallBottom)
        } else {
            listOf(avatarMonogramTop, avatarMonogramBottom)
        }
    )
}

/** The monogram's, of an avatar of any large size. */
@Composable
internal fun monogramFieldBrush(): Brush = monogramBrush(SpiralAvatarSize.medium)

@Composable
internal fun agentBrush(agentId: String): Brush {
    val gradient = AgentAvatarPalette.gradient(agentId, isLight = ElementTheme.isLightTheme)
    return Brush.verticalGradient(listOf(gradient.top, gradient.bottom))
}

@PreviewsDayNight
@Composable
internal fun SpiralPlaceholderAvatarPreview() = ElementPreview {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val sizes = listOf(AvatarSize.InviteSender, AvatarSize.TimelineThreadLatestEventSender, AvatarSize.TimelineSender, AvatarSize.RoomListItem)
        sizes.forEach { size ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val person = AvatarData(id = "@olena:server", name = "Olena", size = size)
                val room = AvatarData(id = "!room:server", name = "Room", size = size)
                val agent = AvatarData(id = "@assistant-olena:server", name = "Olena", size = size)
                SpiralPlaceholderAvatar(avatarData = person, size = size.dp, shape = CircleShape, contentDescription = null)
                Avatar(avatarData = room, avatarType = AvatarType.Room())
                Avatar(avatarData = room, avatarType = AvatarType.Room(heroes = persistentListOf(person), isDm = true))
                Avatar(avatarData = room, avatarType = AvatarType.Room(isTombstoned = true))
                SpiralPlaceholderAvatar(avatarData = agent, size = size.dp, shape = CircleShape, contentDescription = null)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("alex", "person-1", "person-2", "person-3", "person-5", "person-8").forEach { name ->
                Avatar(
                    avatarData = AvatarData(id = "@assistant-$name:server", name = name, size = AvatarSize.TimelineSender),
                    avatarType = AvatarType.User,
                )
            }
        }
    }
}
