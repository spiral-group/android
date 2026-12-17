/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.common

import io.element.android.libraries.agents.api.model.toUserIdOrNull
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.roomMembers

/** The room's members by id, as far as they were read. The room read carries no avatars and no owners' names (W6 § 2.1). */
internal class RoomPeople(private val members: Map<UserId, RoomMember>) {
    fun avatarUrl(userId: UserId?): String? = members[userId]?.avatarUrl

    /** The member, as far as the members were read; null for someone not read, and for an id that isn't a Matrix id. */
    fun member(userId: UserId?): RoomMember? = members[userId]

    /** A name for anyone: the room's, else the MXID's localpart. */
    fun name(userId: UserId): String = members[userId]?.displayName?.takeIf { it.isNotBlank() } ?: localpart(userId.value)

    /** The same for an id as the platform sent it, also one that isn't a Matrix id, which can't be a member (iOS the same). */
    fun name(matrixUserId: String): String = matrixUserId.toUserIdOrNull()?.let(::name) ?: localpart(matrixUserId)

    /**
     * Whether [matrixUserIds] are named as they will stay, by [state] these people were read from ([of]): not before the members are
     * known (`null`); while they are still read ([RoomMembersState.Pending]), only when each of them is among the members held, which a
     * lazily loaded room may not hold yet. A read that finished, or failed, names the rest by their ids.
     */
    fun namesAll(state: RoomMembersState?, matrixUserIds: List<String>): Boolean = when (state) {
        null -> false
        is RoomMembersState.Pending -> matrixUserIds.all { member(it.toUserIdOrNull()) != null }
        RoomMembersState.Unknown, is RoomMembersState.Ready, is RoomMembersState.Error -> true
    }

    private fun localpart(matrixUserId: String) = matrixUserId.removePrefix("@").substringBefore(':')

    companion object {
        fun of(state: RoomMembersState) = RoomPeople(state.roomMembers().orEmpty().associateBy { it.userId })
    }
}
