/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.room

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

class DefaultRoomLeaveWorkTest {
    @Test
    fun `the room is destroyed after the receipts`() = runTest {
        val baseRoom = FakeBaseRoom()
        val room = FakeJoinedRoom(baseRoom = baseRoom)
        val work = DefaultRoomLeaveWork(backgroundScope)
        val receipts = CompletableDeferred<Unit>()
        work.register(room, backgroundScope.launch { receipts.await() })
        work.destroyAfterWork(room)
        runCurrent()
        assertThat(baseRoom.isDestroyed()).isFalse()
        receipts.complete(Unit)
        runCurrent()
        assertThat(baseRoom.isDestroyed()).isTrue()
    }

    @Test
    fun `the room is destroyed after 5 s when the receipts hang`() = runTest {
        val baseRoom = FakeBaseRoom()
        val room = FakeJoinedRoom(baseRoom = baseRoom)
        val work = DefaultRoomLeaveWork(backgroundScope)
        work.register(room, Job())
        work.destroyAfterWork(room)
        advanceTimeBy(4_999)
        assertThat(baseRoom.isDestroyed()).isFalse()
        advanceTimeBy(2)
        assertThat(baseRoom.isDestroyed()).isTrue()
    }

    @Test
    fun `a room with no work is destroyed at once, and finished work is forgotten`() = runTest {
        val baseRoom = FakeBaseRoom()
        val room = FakeJoinedRoom(baseRoom = baseRoom)
        val work = DefaultRoomLeaveWork(backgroundScope)
        work.register(room, Job().apply { complete() })
        work.destroyAfterWork(room)
        assertThat(baseRoom.isDestroyed()).isTrue()
    }

    @Test
    fun `two flows of one room each wait for their own work`() = runTest {
        val first = FakeBaseRoom()
        val second = FakeBaseRoom()
        val firstRoom = FakeJoinedRoom(baseRoom = first)
        val secondRoom = FakeJoinedRoom(baseRoom = second)
        assertThat(firstRoom.roomId).isEqualTo(secondRoom.roomId)
        val work = DefaultRoomLeaveWork(backgroundScope)
        val secondsReceipts = CompletableDeferred<Unit>()
        work.register(secondRoom, backgroundScope.launch { secondsReceipts.await() })
        work.destroyAfterWork(firstRoom)
        assertThat(first.isDestroyed()).isTrue()
        work.destroyAfterWork(secondRoom)
        runCurrent()
        assertThat(second.isDestroyed()).isFalse()
        secondsReceipts.complete(Unit)
        runCurrent()
        assertThat(second.isDestroyed()).isTrue()
    }

    @Test
    fun `a share registered for longer keeps the room past the receipts' five seconds, until it ends`() = runTest {
        val baseRoom = FakeBaseRoom()
        val room = FakeJoinedRoom(baseRoom = baseRoom)
        val work = DefaultRoomLeaveWork(backgroundScope)
        val upload = CompletableDeferred<Unit>()
        work.register(room, Job())
        work.register(room, backgroundScope.launch { upload.await() }, timeLimit = 10.minutes)
        work.destroyAfterWork(room)
        advanceTimeBy(60_000)
        assertThat(baseRoom.isDestroyed()).isFalse()
        upload.complete(Unit)
        runCurrent()
        assertThat(baseRoom.isDestroyed()).isTrue()
    }

    @Test
    fun `a hung share keeps its room for ten minutes and not a moment more`() = runTest {
        val baseRoom = FakeBaseRoom()
        val room = FakeJoinedRoom(baseRoom = baseRoom)
        val work = DefaultRoomLeaveWork(backgroundScope)
        work.register(room, Job(), timeLimit = 10.minutes)
        work.destroyAfterWork(room)
        advanceTimeBy(10.minutes - 1.milliseconds)
        assertThat(baseRoom.isDestroyed()).isFalse()
        advanceTimeBy(2.milliseconds)
        assertThat(baseRoom.isDestroyed()).isTrue()
    }

    @Test
    fun `a session that ends destroys its left rooms at once, a share's wait or not, and no other session's`() = runTest {
        val ending = FakeBaseRoom(sessionId = A_SESSION_ID)
        val other = FakeBaseRoom(sessionId = A_SESSION_ID_2)
        val endingRoom = FakeJoinedRoom(baseRoom = ending)
        val otherRoom = FakeJoinedRoom(baseRoom = other)
        val work = DefaultRoomLeaveWork(backgroundScope)
        work.register(endingRoom, Job(), timeLimit = 10.minutes)
        work.register(otherRoom, Job(), timeLimit = 10.minutes)
        work.destroyAfterWork(endingRoom)
        work.destroyAfterWork(otherRoom)
        runCurrent()
        work.destroyNow(A_SESSION_ID)
        runCurrent()
        assertThat(ending.isDestroyed()).isTrue()
        assertThat(other.isDestroyed()).isFalse()
        advanceTimeBy(10.minutes + 1.milliseconds)
        assertThat(other.isDestroyed()).isTrue()
    }

    // Hardening 5: one instance handed to two flows (Home hands its own over) is left twice, each with its own wait
    @Test
    fun `a session that ends stops every wait of a room left by two flows, not only the last`() = runTest {
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(sessionId = A_SESSION_ID))
        val appScope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext.job))
        val work = DefaultRoomLeaveWork(appScope)
        work.register(room, Job(), timeLimit = 10.minutes)
        work.destroyAfterWork(room)
        work.register(room, Job(), timeLimit = 10.minutes)
        work.destroyAfterWork(room)
        runCurrent()
        assertThat(appScope.coroutineContext.job.children.count { it.isActive }).isEqualTo(2)

        work.destroyNow(A_SESSION_ID)
        runCurrent()
        assertThat(appScope.coroutineContext.job.children.count { it.isActive }).isEqualTo(0)
    }

    @Test
    fun `the first wait of a room left by two flows ending keeps the second's for a session's end`() = runTest {
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(sessionId = A_SESSION_ID))
        val appScope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext.job))
        val work = DefaultRoomLeaveWork(appScope)
        val firstWork = Job()
        work.register(room, firstWork, timeLimit = 10.minutes)
        work.destroyAfterWork(room)
        work.register(room, Job(), timeLimit = 10.minutes)
        work.destroyAfterWork(room)
        runCurrent()
        firstWork.complete()
        runCurrent()
        assertThat(appScope.coroutineContext.job.children.count { it.isActive }).isEqualTo(1)

        work.destroyNow(A_SESSION_ID)
        runCurrent()
        assertThat(appScope.coroutineContext.job.children.count { it.isActive }).isEqualTo(0)
    }

    private fun FakeBaseRoom.isDestroyed() = try {
        assertDestroyed()
        true
    } catch (_: IllegalStateException) {
        false
    }
}
