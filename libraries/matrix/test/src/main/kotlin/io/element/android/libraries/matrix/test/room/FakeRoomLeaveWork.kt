/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.room

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomLeaveWork
import kotlinx.coroutines.Job
import kotlin.time.Duration

/** Keeps what it is given; destroys nothing. */
class FakeRoomLeaveWork : RoomLeaveWork {
    val registered = mutableListOf<Pair<RoomId, Job>>()
    val timeLimits = mutableListOf<Duration>()
    val destroyed = mutableListOf<RoomId>()

    override fun register(room: JoinedRoom, work: Job, timeLimit: Duration) {
        registered += room.roomId to work
        timeLimits += timeLimit
    }

    override fun destroyAfterWork(room: JoinedRoom) {
        destroyed += room.roomId
    }

    val sessionsEnded = mutableListOf<SessionId>()

    override fun destroyNow(sessionId: SessionId) {
        sessionsEnded += sessionId
    }
}
