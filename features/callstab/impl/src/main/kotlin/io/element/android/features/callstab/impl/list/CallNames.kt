/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRecord
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlin.jvm.optionals.getOrNull

/** What a chat looks like in the app now: as much of its [RoomInfo] as a call's row draws. */
internal data class ChatLook(
    /** The title of a chat nobody else is in, in the reader's words, as Chats has it; null for any other, whose rows Rust names. */
    val emptyTitle: String?,
    val avatarUrl: String?,
    val heroes: ImmutableList<MatrixUser>,
    val isTombstoned: Boolean,
) {
    override fun toString(): String = "ChatLook"
}

/**
 * The pictures the app already has for the calls' chats and people: the chats' from the room list, a person's from it too, or from their
 * membership of the chat when it doesn't list them, as after they left it. No profile is asked of the server for it, and a person's is read
 * once while Home lives. Who a row is with is Rust's to say, as that is what is searched.
 */
class CallNames(
    private val client: MatrixClient,
) {
    private val pictures = ConcurrentHashMap<Person, Optional<String>>()

    /** Every chat's look, again only when one of them changes. */
    internal val chats: Flow<Map<RoomId, ChatLook>> = client.roomListService.allRooms.summaries
        .map { rooms -> rooms.associate { it.roomId to it.info.look() } }
        .distinctUntilChanged()

    /** The direct chat's other side in [record], when [look] doesn't list them and nobody has read their picture. */
    private fun unknown(record: SpiralCallRecord, look: ChatLook?): Person? {
        val peer = record.peerUserId?.takeIf { record.isDm && look.hero(it) == null } ?: return null
        return Person(record.roomId, peer).takeIf { !pictures.containsKey(it) }
    }

    /** Whether the pictures of everyone in the rows of [records] are known, or that there is none. */
    internal fun areKnown(records: List<SpiralCallRecord>, chats: Map<RoomId, ChatLook>): Boolean = records.all { unknown(it, chats[it.roomId]) == null }

    /** Reads the picture of whoever is in [records] and nobody has read. One the chat can't give stays without, once asked. */
    internal suspend fun read(records: List<SpiralCallRecord>, chats: Map<RoomId, ChatLook>) {
        records.mapNotNull { unknown(it, chats[it.roomId]) }.distinct().groupBy { it.roomId }.forEach { (roomId, inRoom) ->
            val room = client.getRoom(roomId)
            inRoom.forEach { person -> pictures[person] = Optional.ofNullable(room?.userAvatarUrl(person.userId)?.getOrNull()) }
            room?.destroy()
        }
    }

    internal fun picture(roomId: RoomId, userId: UserId, look: ChatLook?): String? =
        (look.hero(userId) ?: return pictures[Person(roomId, userId)]?.getOrNull()).avatarUrl

    private data class Person(val roomId: RoomId, val userId: UserId)
}

private fun RoomInfo.look() = ChatLook(
    emptyTitle = name.takeIf { isEmptyChat },
    avatarUrl = avatarUrl,
    heroes = heroes,
    isTombstoned = successorRoom != null,
)

private fun ChatLook?.hero(userId: UserId): MatrixUser? = this?.heroes?.firstOrNull { it.userId == userId }
