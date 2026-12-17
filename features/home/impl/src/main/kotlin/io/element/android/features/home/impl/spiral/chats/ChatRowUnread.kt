/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.runtime.Immutable
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.libraries.matrix.api.room.RoomNotificationMode

/** What the end of a row says of the room's unread messages. The shapes differ, not only the colours. */
@Immutable
sealed interface ChatRowUnread {
    data object None : ChatRowUnread

    /** Something unread that notifies of nothing: a muted room, or one on mentions only, with "show all activity". */
    data object Ring : ChatRowUnread

    /** The room was marked as unread, or it is an invite that wasn't opened. */
    data object Dot : ChatRowUnread

    /** A mention that has no number, as in a room on mentions only. */
    data object Mention : ChatRowUnread

    data class Count(val value: Long, val isMention: Boolean) : ChatRowUnread
}

internal val RoomListRoomSummary.isMuted: Boolean
    get() = userDefinedNotificationMode == RoomNotificationMode.MUTE

/** Marked as unread, something to notify about in a room that isn't muted, or an invite that wasn't opened. */
internal fun RoomListRoomSummary.isHighlighted(isInviteSeen: Boolean): Boolean {
    val notifies = !isMuted && (numberOfUnreadNotifications > 0 || numberOfUnreadMentions > 0)
    return isMarkedUnread || notifies || isUnseenInvite(isInviteSeen)
}

/** The rules of iOS's row (decision 333), drawn at the end of the row as on the board. */
internal fun RoomListRoomSummary.rowUnread(
    isInviteSeen: Boolean,
    showAllActivity: Boolean,
): ChatRowUnread {
    if (!isHighlighted(isInviteSeen)) {
        return if (showAllActivity && hasNewContent) ChatRowUnread.Ring else ChatRowUnread.None
    }
    val hasMention = numberOfUnreadMentions > 0 && !isMuted
    return when {
        numberOfUnreadNotifications > 0 -> ChatRowUnread.Count(numberOfUnreadNotifications, isMention = hasMention)
        hasMention -> ChatRowUnread.Mention
        else -> ChatRowUnread.Dot
    }
}

private fun RoomListRoomSummary.isUnseenInvite(isInviteSeen: Boolean) = displayType == RoomSummaryDisplayType.INVITE && !isInviteSeen
