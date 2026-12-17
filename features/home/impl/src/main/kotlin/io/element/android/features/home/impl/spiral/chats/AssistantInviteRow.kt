/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.model.anInviteSender
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.roomListRoomMessage
import io.element.android.libraries.designsystem.theme.roomListRoomName
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The person's own assistant's invite, on top of Chats until they start their chat with it (board 1.1). Start is the only way in, and
 * nothing declines it: the server creates that chat once (ADR-0017). Its picture shows also when invites' pictures are hidden.
 */
@Composable
internal fun AssistantInviteRow(
    row: ChatRowState,
    onClick: () -> Unit,
    onStartClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pinned = stringResource(CommonStrings.common_pinned)
    ChatRowLayout(
        modifier = modifier
            .clickable(onClick = onClick)
            .semantics { stateDescription = pinned },
        avatar = { ChatRowAvatar(row = row) },
    ) {
        Text(
            text = stringResource(SpiralStrings.screen_roomlist_assistant_invite_name),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.roomListRoomName,
            maxLines = if (hasLargeFont) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(SpiralStrings.screen_roomlist_assistant_invite_subtitle),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.roomListRoomMessage,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(12.dp))
        val label = stringResource(SpiralStrings.a11y_assistant_invite_start)
        val hint = stringResource(SpiralStrings.a11y_assistant_invite_start_hint)
        Button(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(TestTags.spiralChatsAssistantStart)
                .semantics {
                    contentDescription = label
                    onClick(label = hint, action = null)
                },
            text = stringResource(SpiralStrings.screen_roomlist_assistant_invite_start),
            size = ButtonSize.MediumLowPadding,
            onClick = onStartClick,
        )
    }
}

internal fun anAssistantInviteRowState(invite: AssistantInvite = AssistantInvite.Own) = aChatRowState(
    aRoomListRoomSummary(
        id = "!assistant:server",
        name = "assistant-olena",
        displayType = RoomSummaryDisplayType.INVITE,
        isDirect = true,
        isDm = true,
        inviteSender = anInviteSender(userId = UserId("@assistant-olena:server"), displayName = "Olena's assistant"),
    ),
).copy(assistantInvite = invite)

@PreviewsDayNight
@Composable
internal fun AssistantInviteRowPreview() = ElementPreview {
    AssistantInviteRow(
        row = anAssistantInviteRowState(),
        onClick = {},
        onStartClick = {},
    )
}
