/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.roomselect.api

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.spiralrules.people.SpiralBridgeUsers

/** Which joined rooms a Spiral picker offers, beside upstream's own rule (joined, not a space). */
sealed interface RoomSelectFilter {
    /**
     * The person's chats an agent can be added to (W5 § 4): not one it is in already as the platform or the room's heroes say, not
     * a chat of two, not one that was replaced.
     */
    data class AddAgent(val agentUserId: UserId, val excludedRoomIds: Set<RoomId>) : RoomSelectFilter

    /**
     * The chats a feed post can be shared into (W12 § 6.10): not one with a bridge's bot or puppet among the heroes its summary names. The
     * server checks every member, so one this misses is still refused.
     */
    data object FeedShare : RoomSelectFilter

    fun accepts(info: RoomInfo): Boolean = when (this) {
        is AddAgent -> info.successorRoom == null &&
            info.id !in excludedRoomIds &&
            info.heroes.none { it.userId == agentUserId } &&
            !(info.isDirect && info.activeMembersCount <= 2)
        FeedShare -> info.heroes.none { SpiralBridgeUsers.isBridgeUser(it.userId.value) }
    }
}
