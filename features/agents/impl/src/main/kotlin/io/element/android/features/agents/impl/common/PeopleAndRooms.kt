/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.element.android.libraries.agents.api.rules.deviceRoomName
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import kotlinx.coroutines.flow.map

/** What a person's Matrix profile says of their name. */
@Immutable
sealed interface ProfileName {
    data object Reading : ProfileName

    /** No name, or the profile couldn't be read: the MXID is all there is. */
    data object None : ProfileName

    data class Name(val value: String) : ProfileName
}

internal fun ProfileName?.nameOrNull(): String? = (this as? ProfileName.Name)?.value

/** A room as this device knows it. */
internal data class RoomOnDevice(
    /** See [deviceRoomName]. */
    val name: String?,
    val isJoined: Boolean,
)

/** The rooms of this device by id. */
@Composable
internal fun rememberRoomsOnDevice(matrixClient: MatrixClient): Map<String, RoomOnDevice> = rememberRoomsOnDeviceOrNull(matrixClient).orEmpty()

/** As [rememberRoomsOnDevice], `null` until the device's list was read once: a row named by it waits for it, rather than change. */
@Composable
internal fun rememberRoomsOnDeviceOrNull(matrixClient: MatrixClient): Map<String, RoomOnDevice>? {
    val rooms by remember {
        matrixClient.roomListService.allRooms.summaries.map { summaries ->
            summaries.associate {
                it.roomId.value to RoomOnDevice(
                    name = deviceRoomName(it.roomId.value, it.info.name),
                    isJoined = it.info.currentUserMembership == CurrentUserMembership.JOINED,
                )
            }
        }
    }.collectAsState(initial = null)
    return rooms
}

/** How a room is called on the hub, in an activity row and on a card (W5 § 4.1): never by its id. */
@Immutable
sealed interface RoomLabel {
    data class Named(val name: String) : RoomLabel

    /** Reads `common_a_conversation`. */
    data object AConversation : RoomLabel
}

/** `null` when there is no room. */
internal fun roomLabel(roomId: String?, rooms: Map<String, RoomOnDevice>): RoomLabel? {
    if (roomId.isNullOrBlank()) return null
    return rooms[roomId]?.name?.let(RoomLabel::Named) ?: RoomLabel.AConversation
}

/** Trimmed and cut to [PREVIEW_LENGTH] characters, with «…» when it was longer (W5 § 3). */
internal fun previewText(text: String): String {
    val trimmed = text.trim()
    if (trimmed.length <= PREVIEW_LENGTH) return trimmed
    // Never half a character that takes two
    val end = if (trimmed[PREVIEW_LENGTH - 1].isHighSurrogate()) PREVIEW_LENGTH - 1 else PREVIEW_LENGTH
    return trimmed.substring(0, end).trimEnd() + "…"
}

internal const val PREVIEW_LENGTH = 160
