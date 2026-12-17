/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.room

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomLeaveWork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.IdentityHashMap
import kotlin.time.Duration

/**
 * The app's, not a session's: a share into an open chat runs outside every session's screens and borrows the room they hold. Rooms are
 * told apart by instance, so two sessions' rooms never mix. A chat already left is no longer in the holder, so when its session ends the
 * session cache asks here ([destroyNow]): its rooms still waiting for work are destroyed at once, not after a share's hour.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultRoomLeaveWork(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) : RoomLeaveWork {
    private class Work(val job: Job, val timeLimit: Duration)

    /** By instance: two flows of one room each destroy their own. */
    private val works = IdentityHashMap<JoinedRoom, MutableList<Work>>()

    // The rooms left and waiting for their work, by instance, each wait of each flow that left one; under `works`' lock
    private val waiting = IdentityHashMap<JoinedRoom, MutableSet<Job>>()

    override fun register(room: JoinedRoom, work: Job, timeLimit: Duration) {
        val entry = Work(work, timeLimit)
        synchronized(works) { works.getOrPut(room) { mutableListOf() }.add(entry) }
        work.invokeOnCompletion {
            synchronized(works) {
                val pending = works[room] ?: return@synchronized
                pending.remove(entry)
                if (pending.isEmpty()) works.remove(room)
            }
        }
    }

    override fun destroyAfterWork(room: JoinedRoom) {
        val pending = synchronized(works) { works.remove(room).orEmpty().toList() }
        if (pending.isEmpty()) {
            room.destroy()
            return
        }
        // Atomic: when the app's scope ends or the session does meanwhile, the room is still destroyed, without waiting
        val wait = appCoroutineScope.launch(start = CoroutineStart.ATOMIC) {
            try {
                coroutineScope {
                    pending.forEach { work -> launch { withTimeoutOrNull(work.timeLimit) { work.job.join() } } }
                }
            } finally {
                room.destroy()
            }
        }
        // One instance handed to two flows is left twice: each wait is kept, and goes, on its own
        synchronized(works) { waiting.getOrPut(room) { mutableSetOf() }.add(wait) }
        wait.invokeOnCompletion {
            synchronized(works) {
                val waits = waiting[room] ?: return@synchronized
                waits.remove(wait)
                if (waits.isEmpty()) waiting.remove(room)
            }
        }
    }

    override fun destroyNow(sessionId: SessionId) {
        val waits = synchronized(works) { waiting.filterKeys { it.sessionId == sessionId }.values.flatten() }
        waits.forEach { it.cancel() }
    }
}
