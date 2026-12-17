/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.room.RoomNotificationMode.ALL_MESSAGES
import io.element.android.libraries.matrix.api.room.RoomNotificationMode.MENTIONS_AND_KEYWORDS_ONLY
import io.element.android.libraries.matrix.api.room.RoomNotificationMode.MUTE
import org.junit.Test

/** The vectors of iOS's HomeScreenRoomTests, as the row draws them. */
class ChatRowUnreadTest {
    @Test
    fun `nothing is unread`() {
        assertRow(isHighlighted = false, unread = ChatRowUnread.None)
    }

    @Test
    fun `everything is unread`() {
        assertRow(marked = true, messages = 5, mentions = 5, notifications = 5, isHighlighted = true, unread = ChatRowUnread.Count(5, isMention = true))
    }

    @Test
    fun `unread messages that don't notify`() {
        assertRow(messages = 5, isHighlighted = false, unread = ChatRowUnread.Ring)
        assertRow(messages = 5, showAllActivity = false, isHighlighted = false, unread = ChatRowUnread.None)
    }

    @Test
    fun `messages that notify`() {
        assertRow(notifications = 5, isHighlighted = true, unread = ChatRowUnread.Count(5, isMention = false))
        assertRow(notifications = 5, showAllActivity = false, isHighlighted = true, unread = ChatRowUnread.Count(5, isMention = false))
    }

    @Test
    fun `a mention without a number`() {
        assertRow(mentions = 5, isHighlighted = true, unread = ChatRowUnread.Mention)
        assertRow(mentions = 1, mode = MENTIONS_AND_KEYWORDS_ONLY, isHighlighted = true, unread = ChatRowUnread.Mention)
    }

    @Test
    fun `a room on mentions only`() {
        assertRow(messages = 10, mode = MENTIONS_AND_KEYWORDS_ONLY, isHighlighted = false, unread = ChatRowUnread.Ring)
        assertRow(messages = 10, mode = MENTIONS_AND_KEYWORDS_ONLY, showAllActivity = false, isHighlighted = false, unread = ChatRowUnread.None)
    }

    @Test
    fun `a room that was marked as unread`() {
        assertRow(marked = true, isHighlighted = true, unread = ChatRowUnread.Dot)
        assertRow(marked = true, showAllActivity = false, isHighlighted = true, unread = ChatRowUnread.Dot)
        assertRow(marked = true, mentions = 5, isHighlighted = true, unread = ChatRowUnread.Mention)
        assertRow(marked = true, mode = MUTE, isHighlighted = true, unread = ChatRowUnread.Dot)
    }

    @Test
    fun `a muted room says nothing of its mentions`() {
        assertRow(messages = 1, mentions = 1, notifications = 1, mode = MUTE, isHighlighted = false, unread = ChatRowUnread.Ring)
        assertRow(mentions = 1, mode = MUTE, showAllActivity = false, isHighlighted = false, unread = ChatRowUnread.None)
        assertRow(
            marked = true,
            messages = 5,
            mentions = 5,
            notifications = 5,
            mode = MUTE,
            isHighlighted = true,
            unread = ChatRowUnread.Count(5, isMention = false),
        )
    }

    @Test
    fun `an invite is a dot until it is opened`() {
        val invite = aRoomListRoomSummary(displayType = RoomSummaryDisplayType.INVITE)
        assertThat(invite.isHighlighted(isInviteSeen = false)).isTrue()
        assertThat(invite.rowUnread(isInviteSeen = false, showAllActivity = false)).isEqualTo(ChatRowUnread.Dot)
        assertThat(invite.isHighlighted(isInviteSeen = true)).isFalse()
        assertThat(invite.rowUnread(isInviteSeen = true, showAllActivity = true)).isEqualTo(ChatRowUnread.None)
    }

    private fun assertRow(
        marked: Boolean = false,
        messages: Long = 0,
        mentions: Long = 0,
        notifications: Long = 0,
        mode: RoomNotificationMode = ALL_MESSAGES,
        showAllActivity: Boolean = true,
        isHighlighted: Boolean,
        unread: ChatRowUnread,
    ) {
        val summary = aRoomListRoomSummary(
            isMarkedUnread = marked,
            numberOfUnreadMessages = messages,
            numberOfUnreadMentions = mentions,
            numberOfUnreadNotifications = notifications,
            notificationMode = mode,
        )
        // Only an invite can be unseen
        assertThat(summary.isHighlighted(isInviteSeen = false)).isEqualTo(isHighlighted)
        assertThat(summary.rowUnread(isInviteSeen = false, showAllActivity = showAllActivity)).isEqualTo(unread)
    }
}
