/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomListRoomSummaryPreviewParam
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.modifiers.onKeyboardContextMenuAction
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.PresenceDot
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.roomListRoomMessage
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.eventformatter.api.SpiralPlainText
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.ui.model.toEmojiText
import io.element.android.libraries.matrix.ui.spiral.color
import io.element.android.libraries.matrix.ui.spiral.lineIcon
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

private val iconSize = 16.dp

/**
 * A chat: Element's row in Spiral's look. To a screen reader it is one element, with the actions of its sheet.
 *
 * @param row what it shows.
 * @param canReportRoom whether the server takes reports of rooms.
 * @param onClick the chat is opened.
 * @param onLongClick the sheet is opened.
 * @param onAction an action of the sheet, chosen without it.
 * @param modifier the modifier of the row.
 */
@Composable
internal fun ChatRow(
    row: ChatRowState,
    canReportRoom: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAction: (ChatRowAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = row.description()
    val actions = row.actions(canReportRoom).map { action ->
        CustomAccessibilityAction(stringResource(action.label)) {
            onAction(action)
            true
        }
    }
    Box(
        modifier = modifier
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(CommonStrings.action_open_context_menu),
                indication = ripple(),
                interactionSource = remember { MutableInteractionSource() },
            )
            .onKeyboardContextMenuAction(onLongClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                customActions = actions
            }
            .testTag(TestTags.spiralChatsRow),
    ) {
        ChatRowLayout(
            modifier = Modifier.clearAndSetSemantics {},
            avatar = { ChatRowAvatar(row) },
        ) {
            ChatRowNameLine(
                name = row.summary.name,
                // A row without a message has the height of the others
                time = row.summary.timestamp.orEmpty(),
                isHighlighted = row.isHighlighted,
                isMuted = row.isMuted,
                statusEmoji = row.summary.dmUserStatus?.toEmojiText(),
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                ChatRowPreview(
                    summary = row.summary,
                    callLine = row.callLine,
                    modifier = Modifier.weight(1f),
                )
                ChatRowEnd(row)
            }
        }
    }
}

@Composable
internal fun ChatRowAvatar(
    row: ChatRowState,
    modifier: Modifier = Modifier,
    hideImage: Boolean = false,
) {
    Box(modifier = modifier) {
        ChatAvatar(summary = row.summary, size = AvatarSize.RoomListItem, hideImage = hideImage)
        if (row.isOnline) {
            PresenceDot(
                avatarSize = AvatarSize.RoomListItem.dp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun ChatRowPreview(
    summary: RoomListRoomSummary,
    callLine: SpiralCall?,
    modifier: Modifier = Modifier,
) {
    val latestEvent = summary.latestEvent
    when {
        summary.isTombstoned -> PreviewText(
            text = AnnotatedString(stringResource(R.string.screen_roomlist_tombstoned_room_description)),
            modifier = modifier,
        )
        latestEvent is LatestEvent.Error -> Row(modifier = modifier) {
            PreviewIcon(isFailure = true)
            PreviewText(
                text = AnnotatedString(stringResource(CommonStrings.common_message_failed_to_send)),
                color = ElementTheme.colors.textCriticalPrimary,
                modifier = Modifier.weight(1f),
            )
        }
        callLine != null -> Row(modifier = modifier) {
            val color = callLine.color()
            Icon(
                modifier = Modifier
                    .padding(top = 2.dp, end = 6.dp)
                    .size(iconSize),
                imageVector = callLine.lineIcon(),
                // The words say it
                contentDescription = null,
                tint = color,
            )
            val content = latestEvent.content()
            PreviewText(
                text = content as? AnnotatedString ?: AnnotatedString(content?.toString().orEmpty()),
                color = color,
                modifier = Modifier
                    .weight(1f)
                    .clipToBounds(),
            )
        }
        else -> Row(modifier = modifier) {
            if (latestEvent is LatestEvent.Sending) {
                PreviewIcon(isFailure = false)
            }
            val content = latestEvent.content()
            PreviewText(
                text = content as? AnnotatedString ?: AnnotatedString(content?.toString().orEmpty()),
                modifier = Modifier
                    .weight(1f)
                    .clipToBounds(),
            )
        }
    }
}

@Composable
private fun SpiralCall.color() = SpiralCallWords.tone(this).color(ElementTheme.colors)

@Composable
private fun PreviewIcon(isFailure: Boolean) {
    Icon(
        modifier = Modifier
            .padding(top = 2.dp, end = 6.dp)
            .size(iconSize),
        imageVector = if (isFailure) CompoundIcons.ErrorSolid() else CompoundIcons.Time(),
        // The row says it
        contentDescription = null,
        tint = if (isFailure) ElementTheme.colors.iconCriticalPrimary else ElementTheme.colors.iconSecondary,
    )
}

/** Always the height of two lines, so that a row keeps its height. */
@Composable
private fun PreviewText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = ElementTheme.colors.roomListRoomMessage,
) {
    Text(
        modifier = modifier,
        text = text,
        color = color,
        style = ElementTheme.typography.fontBodyMdRegular,
        minLines = 2,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A call that goes on, and the unread messages, on the first line of the preview. */
@Composable
private fun ChatRowEnd(row: ChatRowState) {
    if (!row.showsCallBadge && row.unread == ChatRowUnread.None) return
    Row(
        modifier = Modifier
            .padding(start = 16.dp)
            .heightIn(min = ElementTheme.typography.fontBodyMdRegular.lineHeight.toDp()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.showsCallBadge) {
            Icon(
                modifier = Modifier.size(iconSize),
                imageVector = if (row.summary.activeCallIntent == CallIntent.AUDIO) CompoundIcons.VoiceCallSolid() else CompoundIcons.VideoCallSolid(),
                contentDescription = null,
                tint = ElementTheme.colors.iconSuccessPrimary,
            )
        }
        ChatRowUnreadView(row.unread)
    }
}

@PreviewsDayNight
@Composable
internal fun ChatRowPreview(@PreviewParameter(RoomListRoomSummaryPreviewParam::class) summary: RoomListRoomSummary) = ElementPreview {
    ContentToPreview(aChatRowState(summary))
}

@PreviewsDayNight
@Composable
internal fun ChatRowAgentPreview() = ElementPreview {
    ContentToPreview(aDmRowState(userId = "@assistant-olena:server", isOnline = true))
}

/** A group whose latest event is an agent's tools change: the timeline's row, worded by the room list's own words, no sender prefix. */
@PreviewsDayNight
@Composable
internal fun ChatRowToolsChangePreview() = ElementPreview {
    val resources = LocalContext.current.resources
    val locale = LocalConfiguration.current.locales[0]
    val row = ToolsRow(
        lines = listOf(
            ToolsRowLine.TurnedOn(isByYou = false, tool = ToolLabel(RoomToolKind.Translate, language = "uk")),
            ToolsRowLine.TurnedOff(isByYou = false, tool = ToolLabel(RoomToolKind.Correct)),
        ),
        isByYou = false,
    )
    val line = SpiralPlainText.latestRow(
        row = row,
        agentName = "Olena's assistant",
        locale = locale,
        words = { id, args -> resources.getString(id, *args) },
    ).orEmpty()
    ContentToPreview(aChatRowState(aRoomListRoomSummary(name = "Trip to Lviv", timestamp = "10:15", latestEvent = LatestEvent.Synced(line))))
}

/**
 * A call's line (1.0.5): missed, incoming with its length, outgoing with its length, cancelled, my own ring, a live group call that takes
 * the badge's place, a group call others talked in that I missed.
 */
@PreviewsDayNight
@Composable
internal fun ChatRowCallPreview() = ElementPreview {
    fun call(
        outcome: SpiralCall.Outcome,
        direction: SpiralCall.Direction = SpiralCall.Direction.Incoming,
        kind: SpiralCall.Kind = SpiralCall.Kind.Voice,
        isMissed: Boolean = false,
    ) = SpiralCall(outcome, kind, direction, isMissed, ringsUntilMillis = null)

    fun running(isCallerAlone: Boolean, isOwnInCall: Boolean, isGroup: Boolean = false) =
        SpiralCall.Outcome.Running(null, isGroup, isCallerAlone, isOwnInCall, canJoin = !(isOwnInCall && isCallerAlone))
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val rows = listOf(
        "Olena" to call(SpiralCall.Outcome.Missed, isMissed = true),
        "Taras" to call(SpiralCall.Outcome.Answered(lengthSecs = 89), kind = SpiralCall.Kind.Video),
        "Andrii" to call(SpiralCall.Outcome.Answered(lengthSecs = 754), SpiralCall.Direction.Outgoing),
        "Iryna" to call(SpiralCall.Outcome.Cancelled, SpiralCall.Direction.Outgoing, SpiralCall.Kind.Video),
        "Mariia" to call(running(isCallerAlone = true, isOwnInCall = true), SpiralCall.Direction.Outgoing),
        "Trip to Lviv" to call(running(isCallerAlone = false, isOwnInCall = false, isGroup = true)),
        "Family" to call(SpiralCall.Outcome.Group(lengthSecs = 725, isOwnJoined = false), isMissed = true),
    )
    Column {
        rows.forEach { (name, call) ->
            val words = SpiralCallWords.rowLine(call, callerName = name, locale = locale, words = { id, args -> resources.getString(id, *args) })
            ContentToPreview(
                aChatRowState(
                    aRoomListRoomSummary(
                        name = name,
                        timestamp = "10:15",
                        latestEvent = LatestEvent.Synced(words),
                        hasRoomCall = call.outcome is SpiralCall.Outcome.Running,
                        activeCallIntent = CallIntent.AUDIO,
                        latestCall = call,
                        // A person's call is in their DM, the group call in its room
                        isDm = (call.outcome as? SpiralCall.Outcome.Running)?.isGroup != true && call.outcome !is SpiralCall.Outcome.Group,
                        numberOfUnreadMessages = if (call.isMissed) 1 else 0,
                        numberOfUnreadNotifications = if (call.isMissed) 1 else 0,
                    )
                )
            )
        }
    }
}

@Preview(fontScale = 1.5f)
@Composable
internal fun ChatRowLargeFontPreview() = ElementPreview {
    ContentToPreview(aDmRowState(name = "A name that does not fit on its line", mode = RoomNotificationMode.MUTE))
}

@Preview(fontScale = 2f)
@Composable
internal fun ChatRowLargestFontPreview() = ElementPreview {
    ContentToPreview(aDmRowState(name = "A name that does not fit on its line", isOnline = true))
}

@Preview
@Composable
internal fun ChatRowRtlPreview() = ElementPreview {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        ContentToPreview(aDmRowState(name = "שולחן", isOnline = true))
    }
}

@Composable
private fun ContentToPreview(row: ChatRowState) {
    ChatRow(
        row = row,
        canReportRoom = true,
        onClick = {},
        onLongClick = {},
        onAction = {},
    )
}
