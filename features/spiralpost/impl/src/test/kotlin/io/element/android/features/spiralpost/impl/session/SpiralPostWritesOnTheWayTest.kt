/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The writes on their way, per post, and the sessions that show it: who says a move didn't count, who is shown a change, what is kept. */
class SpiralPostWritesOnTheWayTest {
    private val roomId = RoomId("!room:server.org")
    private val postId = EventId("\$post")

    /** A live session showing the post, as the writes on their way see it. */
    private class Shown(private val back: Set<String> = emptySet()) : SpiralPostWritesOnTheWay.Holder {
        /** Stopped, and not yet let go: it says nothing any more. */
        var isStopped = false
        var told = 0
        var publishes = 0

        /** What a publish waits for before it shows the change. */
        var publishWait: suspend () -> Unit = {}
        val refused = mutableListOf<SpiralRawSendException>()

        override suspend fun backOrRedacted(eventIds: Collection<String>) = eventIds.filterTo(mutableSetOf()) { it in back }

        override suspend fun publish() {
            publishWait()
            publishes++
        }

        override fun moveDidNotCount(): Boolean {
            if (isStopped) return false
            told++
            return true
        }

        override fun refused(refusal: SpiralRawSendException) {
            refused += refusal
        }
    }

    private fun TestScope.writes() = SpiralPostWritesOnTheWay(FakeMatrixClient(), backgroundScope)

    private suspend fun SpiralPostWritesOnTheWay.Post.onItsWay(transactionId: String = "spiral-write-1") =
        SpiralPostWritesOnTheWay.Pending(SpiralPendingWrite(opJson = "{}", seq = 1, transactionId = transactionId))
            .also { write -> lock.withLock { pending += write } }

    @Test
    fun `a move that didn't count while the newest session showing the post has stopped is said by the next one down`() = runTest {
        val writes = writes()
        val room = Shown()
        val pinned = Shown()
        writes.hold(roomId, postId, room)
        val post = writes.hold(roomId, postId, pinned)
        val write = post.onItsWay()
        // Back from the pinned list: its session stopped, and isn't let go yet
        pinned.isStopped = true
        writes.letGoOf(post, write, isTold = true)
        assertThat(room.told).isEqualTo(1)
        assertThat(pinned.told).isEqualTo(0)
    }

    @Test
    fun `a move that didn't count while the only session showing the post has stopped is said by the next session that shows it`() = runTest {
        val writes = writes()
        val first = Shown()
        val post = writes.hold(roomId, postId, first)
        val write = post.onItsWay()
        first.isStopped = true
        writes.letGoOf(post, write, isTold = true)
        writes.letGo(post, first)
        val next = Shown()
        assertThat(writes.hold(roomId, postId, next)).isSameInstanceAs(post)
        assertThat(next.told).isEqualTo(1)
    }

    @Test
    fun `a session that stopped before it took the post over doesn't swallow the move that didn't count`() = runTest {
        val writes = writes()
        val first = Shown()
        val post = writes.hold(roomId, postId, first)
        val write = post.onItsWay()
        writes.letGo(post, first)
        writes.letGoOf(post, write, isTold = true)
        // A session stopped as it started still holds the post for a moment: it can't say it
        val stopping = Shown().apply { isStopped = true }
        writes.hold(roomId, postId, stopping)
        writes.letGo(post, stopping)
        val next = Shown()
        writes.hold(roomId, postId, next)
        assertThat(next.told).isEqualTo(1)
    }

    @Test
    fun `a move that didn't count in a room the person left, with nobody showing the post, isn't kept until sign-out`() = runTest {
        val writes = writes()
        val first = Shown()
        val post = writes.hold(roomId, postId, first)
        val write = post.onItsWay()
        writes.letGo(post, first)
        writes.letGoOf(post, write, isTold = true, left = true)
        // Forgotten: the next look at the post starts afresh, and nobody is told about a room they left
        val next = Shown()
        assertThat(writes.hold(roomId, postId, next)).isNotSameInstanceAs(post)
        assertThat(next.told).isEqualTo(0)
    }

    @Test
    fun `a let-go cancelled while one session shows it still shows it to the others`() = runTest {
        val writes = writes()
        val room = Shown()
        val pinned = Shown()
        writes.hold(roomId, postId, room)
        val post = writes.hold(roomId, postId, pinned)
        val write = post.onItsWay()
        val gate = CompletableDeferred<Unit>()
        room.publishWait = { gate.await() }
        val lettingGo = backgroundScope.launch { writes.letGoOf(post, write) }
        runCurrent()
        lettingGo.cancel()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertThat(post.pending).isEmpty()
        assertThat(room.publishes).isEqualTo(1)
        assertThat(pinned.publishes).isEqualTo(1)
    }

    @Test
    fun `a write that landed and is back is shown to every session that shows the post`() = runTest {
        val writes = writes()
        val room = Shown()
        val pinned = Shown(back = setOf("\$e1"))
        writes.hold(roomId, postId, room)
        val post = writes.hold(roomId, postId, pinned)
        val write = post.onItsWay()
        writes.landed(post, write, EventId("\$e1"))
        assertThat(write.eventId).isEqualTo("\$e1")
        assertThat(room.publishes).isEqualTo(1)
        assertThat(pinned.publishes).isEqualTo(1)
    }

    @Test
    fun `a write known by its event keeps it when a send still under way answers a copy`() = runTest {
        val writes = writes()
        val post = writes.hold(roomId, postId, Shown())
        val write = post.onItsWay()
        writes.landed(post, write, EventId("\$first"))
        writes.landed(post, write, EventId("\$copy"))
        assertThat(write.eventId).isEqualTo("\$first")
    }
}
