/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.libraries.designsystem.components.async.AsyncActionView
import io.element.android.libraries.designsystem.components.async.AsyncActionViewDefaults
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.modifiers.niceClickable
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.ui.components.CreateDmConfirmationBottomSheet
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

private const val LARGE_FONT_SCALE = 1.5f
private val barHeight = 10.dp

/** At the large fonts the trailing label has no room: what a tap does goes into the subtitle, as on iOS's accessibility sizes. */
private val hasLargeFont: Boolean
    @Composable
    @ReadOnlyComposable
    get() = LocalDensity.current.fontScale >= LARGE_FONT_SCALE

/** «Chats» over the chats, once people may follow them. */
internal fun LazyListScope.chatsPeopleChatsHeader(state: ChatsPeopleState) {
    if (!state.showsChatsHeader) return
    item(key = "spiral-people-chats-header") {
        SectionHeader(stringResource(R.string.screen_search_tab_chats))
    }
}

/** «People in Spiral» with its people or one placeholder row of a person's size, or nothing. */
internal fun LazyListScope.chatsPeopleSection(state: ChatsPeopleState) {
    when (val section = state.section) {
        PeopleSection.Hidden -> Unit
        PeopleSection.Loading -> {
            item(key = "spiral-people-header") { SectionHeader(stringResource(SpiralStrings.screen_search_people_title)) }
            item(key = "spiral-people-placeholder") { PersonPlaceholderRow() }
        }
        is PeopleSection.People -> {
            item(key = "spiral-people-header") { SectionHeader(stringResource(SpiralStrings.screen_search_people_title)) }
            itemsIndexed(
                items = section.people,
                key = { _, person -> "spiral-person:${person.user.userId.value}" },
            ) { index, person ->
                PersonRow(
                    person = person,
                    isLast = index == section.people.lastIndex,
                    onClick = { state.eventSink(ChatsPeopleEvent.SelectPerson(person)) },
                )
            }
        }
    }
}

/** Opening a person's chat: Start chat's progress, its confirmation of a new chat, and its error. */
@Composable
internal fun ChatsPeopleOpenChatView(
    state: ChatsPeopleState,
    onOpenRoom: (RoomId) -> Unit,
) {
    AsyncActionView(
        async = state.openChat,
        progressDialog = { AsyncActionViewDefaults.ProgressDialog(progressText = stringResource(CommonStrings.common_starting_chat)) },
        onSuccess = { roomId ->
            state.eventSink(ChatsPeopleEvent.ResetOpenChat)
            onOpenRoom(roomId)
        },
        errorMessage = { stringResource(SpiralStrings.spiral_screen_start_chat_error_starting_chat) },
        onErrorDismiss = { state.eventSink(ChatsPeopleEvent.ResetOpenChat) },
        confirmationDialog = { data ->
            if (data is ConfirmingStartDmWithMatrixUser) {
                CreateDmConfirmationBottomSheet(
                    matrixUser = data.matrixUser,
                    isUserIdentityUnknown = data.isUserIdentityUnknown,
                    onSendInvite = { state.eventSink(ChatsPeopleEvent.StartChat(data.matrixUser)) },
                    onDismiss = { state.eventSink(ChatsPeopleEvent.ResetOpenChat) },
                )
            }
        },
    )
}

@Composable
private fun SectionHeader(title: String) {
    ListSectionHeader(
        title = title,
        hasDivider = false,
        modifier = Modifier.semantics { heading() },
    )
}

/** A person: avatar, name and handle, and whether a chat with them exists or a tap starts a new one. */
@Composable
private fun PersonRow(
    person: SearchPerson,
    isLast: Boolean,
    onClick: () -> Unit,
) {
    val hasChat = person.existingRoomId != null
    val largeFont = hasLargeFont
    val status = when {
        hasChat -> stringResource(SpiralStrings.screen_search_people_has_chat)
        largeFont -> stringResource(SpiralStrings.screen_search_people_new_chat)
        else -> null
    }
    // The handle reads left to right whatever the language around it
    val handle = person.handle.takeIf { person.user.displayName != null }?.let { "\u2066$it\u2069" }
    // At the large fonts a long handle would cut what a tap does off: it gets a line of its own
    val parts = listOfNotNull(handle, status)
    val subtitles = if (largeFont) parts else listOfNotNull(parts.joinToString(stringResource(SpiralStrings.common_call_length_separator)).ifEmpty { null })
    // What a tap does, read with the row
    val clickLabel = stringResource(if (hasChat) SpiralStrings.screen_agent_in_room_open_chat else SpiralStrings.screen_search_people_new_chat)
    PersonRowLayout(
        isLast = isLast,
        modifier = Modifier
            .semantics {
                this.onClick(label = clickLabel) {
                    onClick()
                    true
                }
            }
            .niceClickable(onClick = onClick),
    ) {
        Avatar(
            avatarData = person.user.getAvatarData(AvatarSize.SearchRoomListItem),
            avatarType = AvatarType.User,
            showsAgentBadge = false,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = person.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = ElementTheme.typography.fontBodyLgRegular.let { if (person.user.displayName == null) it.forMatrixId() else it },
                color = ElementTheme.colors.textPrimary,
            )
            subtitles.forEach { subtitle ->
                Text(
                    text = subtitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
        }
        if (!largeFont) {
            if (hasChat) {
                // The subtitle says it in words
                Icon(
                    imageVector = CompoundIcons.Chat(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconAccentPrimary,
                )
            } else {
                Text(
                    text = stringResource(SpiralStrings.screen_search_people_new_chat),
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = ElementTheme.colors.textActionAccent,
                )
            }
        }
    }
}

/** One row at a person's final size, so that the first answer replaces it in place; one element to a screen reader. */
@Composable
private fun PersonPlaceholderRow() {
    val label = stringResource(CommonStrings.common_loading)
    PersonRowLayout(isLast = true, modifier = Modifier.clearAndSetSemantics { contentDescription = label }) {
        Box(
            modifier = Modifier
                .size(AvatarSize.SearchRoomListItem.dp)
                .background(ElementTheme.colors.placeholderBackground, CircleShape)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Bar(style = ElementTheme.typography.fontBodyLgRegular, width = 140.dp)
            Bar(style = ElementTheme.typography.fontBodyMdRegular, width = 96.dp)
            // A person's row has what a tap does on a line of its own there
            if (hasLargeFont) Bar(style = ElementTheme.typography.fontBodyMdRegular, width = 72.dp)
        }
    }
}

/** The geometry of the chat results above: Element's search row. */
@Composable
private fun PersonRowLayout(
    isLast: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val separator = ElementTheme.colors.separatorSecondary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                if (!isLast) {
                    val stroke = 1.dp.toPx()
                    drawLine(separator, Offset(0f, size.height - stroke), Offset(size.width, size.height - stroke), stroke)
                }
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** An empty text of [style]'s height, with a bar over its middle. */
@Composable
private fun Bar(style: TextStyle, width: Dp) {
    val color = ElementTheme.colors.placeholderBackground
    Text(
        modifier = Modifier
            .width(width)
            .drawWithContent {
                val height = barHeight.toPx()
                drawRoundRect(
                    color = color,
                    topLeft = Offset(0f, (size.height - height) / 2),
                    size = Size(size.width, height),
                    cornerRadius = CornerRadius(height / 2),
                )
            },
        text = "",
        style = style,
    )
}
