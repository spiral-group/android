/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRow
import io.element.android.libraries.matrix.ui.model.getAvatarData
import kotlinx.collections.immutable.toImmutableList

/**
 * Rust's row, drawn: its newest call, and the pictures of [names]. It leaves out nothing and orders nothing, and the name is Rust's: what is
 * searched is what is seen. Only a chat nobody else is in has the title it has in Chats, where Rust gives the bare names of who was there.
 */
internal fun SpiralCallRow.toState(chats: Map<RoomId, ChatLook>, names: CallNames, dateFormatter: DateFormatter): CallRowState {
    val shown = calls.first()
    val look = chats[shown.roomId]
    val peer = shown.peerUserId?.takeIf { shown.isDm }
    val shownName = if (peer == null) look?.emptyTitle ?: name else name ?: peer.value
    return CallRowState(
        id = rowId,
        callIds = calls.map { it.callId }.toImmutableList(),
        roomId = shown.roomId,
        call = shown.call,
        name = shownName,
        avatar = AvatarData(
            id = peer?.value ?: shown.roomId.value,
            name = shownName,
            // The chat's own picture first, as in Chats
            url = look?.avatarUrl ?: peer?.let { names.picture(shown.roomId, it, look) },
            size = AvatarSize.RoomListItem,
        ),
        avatarType = if (peer != null) {
            AvatarType.User
        } else {
            AvatarType.Room(
                isTombstoned = look?.isTombstoned == true,
                heroes = look?.heroes.orEmpty().map { it.getAvatarData(AvatarSize.RoomListItem) }.toImmutableList(),
                isDm = shown.isDm,
            )
        },
        time = dateFormatter.format(timestamp = shown.rangMillis, mode = DateFormatterMode.TimeOrShortDay, useRelative = true),
        spokenTime = dateFormatter.format(timestamp = shown.rangMillis, mode = DateFormatterMode.TimeOrDate, useRelative = true),
        tap = tap,
        canDelete = canDelete,
    )
}
