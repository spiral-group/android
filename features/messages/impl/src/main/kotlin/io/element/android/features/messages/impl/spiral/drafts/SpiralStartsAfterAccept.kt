/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * The agent DMs in which a post's start, held while the DM was an invite, runs now that the person accepted it (D11, operator 2026-12-21):
 * the start belongs to the chat it was asked from, which is out of sight under the DM, so the DM's own screen shows «Starting chat…» for
 * it. One per session; nothing of it outlives the process.
 */
@SingleIn(SessionScope::class)
@Inject
class SpiralStartsAfterAccept {
    private val rooms = MutableStateFlow<Map<RoomId, Int>>(emptyMap())

    /** Whether a held start runs in the DM [roomId] now. */
    fun isStartingIn(roomId: RoomId): Flow<Boolean> = rooms.map { roomId in it }.distinctUntilChanged()

    /** Runs [block], a held start in the DM [roomId], shown on that DM's screen while it runs. */
    suspend fun <T> startingIn(roomId: RoomId, block: suspend () -> T): T {
        rooms.update { it + (roomId to (it[roomId] ?: 0) + 1) }
        return try {
            block()
        } finally {
            rooms.update { held ->
                val left = (held[roomId] ?: 1) - 1
                if (left > 0) held + (roomId to left) else held - roomId
            }
        }
    }
}
