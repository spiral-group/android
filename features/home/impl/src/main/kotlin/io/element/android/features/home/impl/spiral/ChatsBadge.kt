/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.invite.api.SeenInvitesStore
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The number on the Chats tab: how many rooms matter (decision 256), and not how many messages, whatever the list's filter is.
 */
@SingleIn(SessionScope::class)
@Inject
class ChatsBadge(
    roomListService: RoomListService,
    seenInvitesStore: SeenInvitesStore,
) {
    val count: Flow<Int> = combine(
        roomListService.allRooms.summaries,
        seenInvitesStore.seenRoomIds(),
    ) { rooms, seenInvites ->
        rooms.count { it.info.countsTowardsChatsBadge(isInviteSeen = it.roomId in seenInvites) }
    }.distinctUntilChanged()
}

/**
 * A room that isn't muted with something to notify about (a room on mentions only notifies about mentions), a room marked as unread,
 * or an invite that wasn't opened. "Show all activity" does not change it. Spaces are hidden.
 */
internal fun RoomInfo.countsTowardsChatsBadge(isInviteSeen: Boolean): Boolean {
    if (isSpace) return false
    val isMuted = userDefinedNotificationMode == RoomNotificationMode.MUTE
    val notifies = !isMuted && (numUnreadNotifications > 0 || numUnreadMentions > 0)
    val isUnseenInvite = currentUserMembership == CurrentUserMembership.INVITED && !isInviteSeen
    return notifies || isMarkedUnread || isUnseenInvite
}
