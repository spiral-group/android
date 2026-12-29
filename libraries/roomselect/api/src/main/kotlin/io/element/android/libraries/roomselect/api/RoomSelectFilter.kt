/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.roomselect.api

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind

/** Which joined rooms a Spiral picker offers, beside upstream's own rule (joined, not a space). */
sealed interface RoomSelectFilter {
    /**
     * The person's chats an agent can be added to (W5 § 4): not one it is in already as the platform or the room's heroes say, not
     * a chat of two, not one that was replaced, and only one the person may invite into, as Rust answers it (unknown is no).
     */
    data class AddAgent(val agentUserId: UserId, val excludedRoomIds: Set<RoomId>) : RoomSelectFilter {
        /** A group chat at all, the agent in it or not: not a chat of two, not one that was replaced. */
        fun isGroupChat(info: RoomInfo): Boolean = info.successorRoom == null && !(info.isDirect && info.activeMembersCount <= 2)

        /** A chat the agent can be added to; who else is in it doesn't matter. */
        fun accepts(info: RoomInfo): Boolean = isGroupChat(info) &&
            info.id !in excludedRoomIds &&
            info.heroes.none { it.userId == agentUserId } &&
            info.roomPowerLevels?.canOwnUserInvite == true
    }

    /**
     * The chats a feed post can be shared into (W12 § 6.10): not one with a hero its summary names that Rust calls a bridge's bot or
     * puppet. The server checks every member, so one this misses is still refused.
     */
    data object FeedShare : RoomSelectFilter

    /**
     * Whether the picker offers the room [info] describes.
     *
     * @param info the room.
     * @param accountKind who an account is, as the session's Rust answers it ([io.element.android.libraries.matrix.api.spiral.SpiralClient.accountKind]).
     */
    fun accepts(info: RoomInfo, accountKind: (String) -> SpiralAccountKind): Boolean = when (this) {
        is AddAgent -> accepts(info)
        FeedShare -> info.heroes.none { accountKind(it.userId.value) == SpiralAccountKind.BRIDGE }
    }
}
