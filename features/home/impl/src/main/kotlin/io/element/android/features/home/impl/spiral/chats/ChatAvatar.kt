/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType

/** The avatar of a chat in Chats and in its search. The name says who is an agent, so there is no badge. */
@Composable
internal fun ChatAvatar(
    summary: RoomListRoomSummary,
    size: AvatarSize,
    modifier: Modifier = Modifier,
    hideImage: Boolean = false,
) {
    val type = summary.avatarType()
    Avatar(
        avatarData = (if (type.isPerson) summary.personAvatarData() else summary.avatarData).copy(size = size),
        // A person's avatar is drawn as theirs and not as their room's, so that it can do without the badge
        avatarType = if (type.isPerson) AvatarType.User else type,
        modifier = modifier,
        hideImage = hideImage,
        showsAgentBadge = false,
    )
}

internal fun RoomListRoomSummary.avatarType() = AvatarType.Room(isTombstoned = isTombstoned, heroes = heroes, isDm = isDm)

/** The other side, unless the chat has a picture of its own. An invite has no heroes: who sent it says whose it is. */
internal fun RoomListRoomSummary.personAvatarData(): AvatarData = when {
    displayType == RoomSummaryDisplayType.INVITE -> inviteSender?.let { avatarData.copy(id = it.userId.value) } ?: avatarData
    avatarData.url != null -> avatarData
    else -> heroes.firstOrNull() ?: avatarData
}
