/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.model.anInviteSender
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.designsystem.atomic.molecules.InviteButtonsRowMolecule
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.isolatedLtr
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.roomListRoomMessage
import io.element.android.libraries.designsystem.theme.roomListRoomName
import io.element.android.libraries.matrix.api.core.RoomAlias
import io.element.android.libraries.matrix.ui.components.InviteSenderView
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** An invite: what Element's row has, in the geometry of the others. */
@Composable
internal fun InviteRow(
    row: ChatRowState,
    hideAvatars: Boolean,
    onClick: () -> Unit,
    onAcceptClick: () -> Unit,
    /** `null` when the invite may be the person's own assistant's: nothing declines it. */
    onDeclineClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val summary = row.summary
    ChatRowLayout(
        modifier = modifier
            .clickable(onClick = onClick)
            .testTag(TestTags.spiralChatsInvite),
        avatar = { ChatRowAvatar(row = row, hideImage = hideAvatars) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val description = row.nameDescription()
            Text(
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = description },
                text = summary.name.orNoRoomName(),
                style = ElementTheme.typography.fontBodyLgMedium,
                fontStyle = FontStyle.Italic.takeIf { summary.name == null },
                color = ElementTheme.colors.roomListRoomName,
                maxLines = if (hasLargeFont) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.unread != ChatRowUnread.None) {
                val label = stringResource(CommonStrings.a11y_notifications_new_messages)
                ChatRowUnreadView(
                    unread = row.unread,
                    modifier = Modifier.semantics { contentDescription = label },
                )
            }
        }
        val inviteSender = summary.inviteSender
        if (summary.isDm) {
            inviteSender?.let { IdLine(id = it.userId.value) }
        } else if (inviteSender != null) {
            Spacer(modifier = Modifier.height(4.dp))
            InviteSenderView(
                modifier = Modifier.fillMaxWidth(),
                inviteSender = inviteSender,
                hideAvatarImage = hideAvatars,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        InviteButtons(onAcceptClick = onAcceptClick, onDeclineClick = onDeclineClick)
    }
}

/** One under the other with a large font, so that neither is cut. */
@Composable
private fun InviteButtons(
    onAcceptClick: () -> Unit,
    onDeclineClick: (() -> Unit)?,
) {
    if (onDeclineClick == null) {
        Button(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(CommonStrings.action_accept),
            size = ButtonSize.MediumLowPadding,
            onClick = onAcceptClick,
        )
    } else if (hasLargeFont) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(CommonStrings.action_accept),
                size = ButtonSize.MediumLowPadding,
                onClick = onAcceptClick,
            )
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(CommonStrings.action_decline),
                size = ButtonSize.MediumLowPadding,
                onClick = onDeclineClick,
            )
        }
    } else {
        InviteButtonsRowMolecule(
            onAcceptClick = onAcceptClick,
            onDeclineClick = onDeclineClick,
        )
    }
}

/** A room that the person asked to join, from elsewhere: Spiral has no knocking. */
@Composable
internal fun KnockRow(
    row: ChatRowState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ChatRowLayout(
        modifier = modifier.clickable(onClick = onClick),
        avatar = { ChatRowAvatar(row) },
    ) {
        ChatRowNameLine(name = row.summary.name, time = null)
        row.summary.canonicalAlias?.let {
            IdLine(id = it.value)
            Spacer(modifier = Modifier.height(4.dp))
        }
        SecondaryLine(text = stringResource(R.string.screen_roomlist_knock_event_sent_description))
    }
}

/** An id, which wraps with a large font, and only after its ":" and "."; a screen reader has it as it is. */
@Composable
private fun IdLine(id: String) {
    SecondaryLine(
        text = id.drawnId(),
        modifier = Modifier.semantics { contentDescription = id },
        maxLines = if (hasLargeFont) MAX_ID_LINES else 1,
    )
}

/** Isolated, so that it starts with its sign also among words that are read from the right. */
internal fun String.drawnId() = replace(Regex("[:.]"), "\$0\u200B").isolatedLtr()

private const val MAX_ID_LINES = 3

@Composable
private fun SecondaryLine(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    Text(
        modifier = modifier,
        text = text,
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.roomListRoomMessage,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@PreviewsDayNight
@Composable
internal fun InviteRowPreview() = ElementPreview {
    Column {
        InviteRow(
            row = aChatRowState(aRoomListRoomSummary(displayType = RoomSummaryDisplayType.INVITE, inviteSender = anInviteSender())),
            hideAvatars = false,
            onClick = {},
            onAcceptClick = {},
            onDeclineClick = {},
        )
        // An assistant's whose owner isn't known yet: nothing declines it
        InviteRow(
            row = anAssistantInviteRowState(AssistantInvite.Unconfirmed(isReading = false)),
            hideAvatars = false,
            onClick = {},
            onAcceptClick = {},
            onDeclineClick = null,
        )
    }
}

@PreviewsDayNight
@Composable
internal fun KnockRowPreview() = ElementPreview {
    KnockRow(
        row = aChatRowState(aRoomListRoomSummary(displayType = RoomSummaryDisplayType.KNOCKED, canonicalAlias = RoomAlias("#knock:server"))),
        onClick = {},
    )
}
