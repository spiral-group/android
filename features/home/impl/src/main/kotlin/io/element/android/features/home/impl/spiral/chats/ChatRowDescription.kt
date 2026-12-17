/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/** The row as a screen reader says it, in the order of W10 § 5.2. */
@Composable
internal fun ChatRowState.description(): String = listOfNotNull(
    nameDescription(),
    summary.dmUserStatus?.spoken(),
    if (isOnline) stringResource(SpiralStrings.common_presence_online) else null,
    unread.description(),
    if (isMuted) stringResource(CommonStrings.a11y_notifications_muted) else null,
    if (summary.hasRoomCall) stringResource(CommonStrings.a11y_notifications_ongoing_call) else null,
    summary.timestamp,
    summary.previewDescription(),
).filter { it.isNotBlank() }.joinToString()

@Composable
internal fun ChatRowState.nameDescription(): String = listOfNotNull(
    summary.name.orNoRoomName(),
    if (isAgent) stringResource(SpiralStrings.screen_native_call_agent_center_foreign_detail_title) else null,
).joinToString()

/** A DM's person's status (1.0.4), as its row draws it after the name: its text, or its emoji when it has none. */
@Composable
private fun DisplayedStatus.spoken(): String = when (this) {
    is DisplayedStatus.UserSet -> status.text.ifBlank { status.emoji }
    is DisplayedStatus.InCall -> stringResource(CommonStrings.common_on_a_call)
}

@Composable
private fun ChatRowUnread.description(): String? = when (this) {
    ChatRowUnread.None -> null
    ChatRowUnread.Ring -> stringResource(R.string.screen_roomlist_filter_unreads)
    ChatRowUnread.Dot -> stringResource(CommonStrings.a11y_notifications_new_messages)
    ChatRowUnread.Mention -> stringResource(CommonStrings.a11y_notifications_new_mentions)
    is ChatRowUnread.Count -> {
        val count = value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val messages = pluralStringResource(SpiralPlurals.spiral_notification_new_messages_for_room, count, count)
        if (isMention) messages + ", " + stringResource(CommonStrings.a11y_notifications_new_mentions) else messages
    }
}

@Composable
private fun RoomListRoomSummary.previewDescription(): String? = when {
    isTombstoned -> stringResource(R.string.screen_roomlist_tombstoned_room_description)
    latestEvent is LatestEvent.Error -> stringResource(CommonStrings.common_message_failed_to_send)
    latestEvent is LatestEvent.Sending -> listOfNotNull(stringResource(CommonStrings.common_sending), latestEvent.content()).joinToString()
    else -> latestEvent.content()?.toString()
}
