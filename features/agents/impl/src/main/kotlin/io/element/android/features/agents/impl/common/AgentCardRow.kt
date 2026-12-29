/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings

/** An agent as the Agents tab lists it: the avatar, the name, what it is, its status and its chats and tools. */
@Composable
internal fun AgentCardRow(
    card: AgentCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(
            avatarData = card.avatarData(AvatarSize.RoomListItem),
            avatarType = AvatarType.User,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = card.displayName,
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.kind == AgentKind.PersonalAssistant) {
                Text(
                    text = stringResource(SpiralStrings.screen_agent_detail_kind_personal_assistant),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
            agentStatus(card.isPaused, card.lifecycle)?.let { AgentStatusLine(it) }
            Text(
                text = chatsAndTools(roomCount = card.roomCount, toolCount = card.toolCount),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        ForwardChevron()
    }
}

/** «Online» with the green dot, or «Paused» with its sign. */
@Composable
internal fun AgentStatusLine(
    status: AgentStatus,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (status) {
            AgentStatus.Online -> Box(
                modifier = Modifier
                    .size(8.sp.toDp())
                    .background(ElementTheme.colors.iconSuccessPrimary, CircleShape)
            )
            AgentStatus.Paused -> Icon(
                imageVector = CompoundIcons.PauseSolid(),
                contentDescription = null,
                tint = ElementTheme.colors.iconSecondary,
                modifier = Modifier.size(14.sp.toDp()),
            )
        }
        Text(
            text = stringResource(
                when (status) {
                    AgentStatus.Online -> SpiralStrings.screen_agent_space_agent_presence_online
                    AgentStatus.Paused -> SpiralStrings.screen_agents_paused
                }
            ),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
        )
    }
}

/** «2 chats · 1 tool», the parts apart by the language's separator: a «·» reads as a zero beside a Persian digit. */
@Composable
internal fun chatsAndTools(roomCount: Int, toolCount: Int): String = listOf(
    pluralStringResource(SpiralPlurals.screen_agents_chat_count, roomCount, roomCount),
    pluralStringResource(SpiralPlurals.screen_agents_tool_count, toolCount, toolCount),
).joinToString(separator = stringResource(SpiralStrings.common_call_length_separator))

/** The way into a page, pointing to the end of the line in either direction of writing: Compound's chevron mirrors itself (autoMirrored). */
@Composable
internal fun ForwardChevron(modifier: Modifier = Modifier) {
    Icon(
        imageVector = CompoundIcons.ChevronRight(),
        contentDescription = null,
        tint = ElementTheme.colors.iconTertiary,
        modifier = modifier,
    )
}

internal fun AgentCard.avatarData(size: AvatarSize) = AvatarData(id = userId.value, name = displayName, url = avatarUrl, size = size)

@PreviewsDayNight
@Composable
internal fun AgentCardRowPreview(@PreviewParameter(AgentCardPreviewParam::class) card: AgentCard) = ElementPreview {
    AgentCardRow(card = card, onClick = {})
}
