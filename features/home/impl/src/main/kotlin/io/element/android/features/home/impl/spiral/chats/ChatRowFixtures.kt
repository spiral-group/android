/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.user.DisplayedStatus

internal fun aChatRowState(
    summary: RoomListRoomSummary = aRoomListRoomSummary(),
    isInviteSeen: Boolean = false,
    showAllActivity: Boolean = true,
    onlinePeople: Set<UserId> = emptySet(),
    isCallShown: Boolean = summary.hasRoomCall,
) = summary.toChatRowState(
    isInviteSeen = isInviteSeen,
    showAllActivity = showAllActivity,
    onlinePeople = onlinePeople,
    isCallShown = isCallShown,
)

internal fun aDmRowState(
    userId: String = "@olena:server",
    name: String = "Olena",
    isOnline: Boolean = false,
    mode: RoomNotificationMode? = null,
    notifications: Long = 2,
    status: DisplayedStatus? = null,
) = aChatRowState(
    summary = aRoomListRoomSummary(
        name = name,
        isDirect = true,
        isDm = true,
        heroes = listOf(AvatarData(id = userId, name = name, size = AvatarSize.RoomListItem)),
        timestamp = "10:15",
        latestEvent = LatestEvent.Synced("See you at the kiosk by the river, the one with the blue roof, at seven"),
        numberOfUnreadMessages = notifications,
        numberOfUnreadNotifications = notifications,
        notificationMode = mode,
        dmUserStatus = status,
    ),
    onlinePeople = if (isOnline) setOf(UserId(userId)) else emptySet(),
)
