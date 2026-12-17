/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.start

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralOpenedThreads
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * [SpiralOpenedThreads], in memory: a thread opened before the app restarted, or whose screen closed, is one the person opened in the DM.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultSpiralOpenedThreads : SpiralOpenedThreads {
    private val rooms = ConcurrentHashMap<EventId, RoomId>()
    private val publishRooms = ConcurrentHashMap<EventId, RoomId>()
    private val requests = MutableSharedFlow<EventId>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override fun opened(threadRoot: EventId, overRoomId: RoomId, publishRoomId: RoomId?) {
        rooms[threadRoot] = overRoomId
        if (publishRoomId != null) publishRooms[threadRoot] = publishRoomId else publishRooms.remove(threadRoot)
    }

    override fun overRoom(threadRoot: EventId): RoomId? = rooms[threadRoot]

    override fun publishRoom(threadRoot: EventId): RoomId? = publishRooms[threadRoot]

    override val closeRequests: SharedFlow<EventId> = requests

    override fun close(threadRoot: EventId) {
        requests.tryEmit(threadRoot)
    }

    override fun closed(threadRoot: EventId) {
        rooms.remove(threadRoot)
        publishRooms.remove(threadRoot)
    }

    // One per room, the newest: the room goes to the last post sent into it
    private val posts = MutableStateFlow<Map<RoomId, EventId>>(emptyMap())

    override fun published(roomId: RoomId, postId: EventId) = posts.update { it + (roomId to postId) }

    override val publishedPosts: StateFlow<Map<RoomId, EventId>> = posts.asStateFlow()

    // Only the post it went to: a newer one published meanwhile still waits
    override fun jumped(roomId: RoomId, postId: EventId) = posts.update { if (it[roomId] == postId) it - roomId else it }
}
