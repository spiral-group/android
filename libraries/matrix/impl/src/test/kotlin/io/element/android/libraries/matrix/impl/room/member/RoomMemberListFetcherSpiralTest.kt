/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.room.member

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoomMembersIterator
import io.element.android.libraries.matrix.impl.room.member.RoomMemberListFetcher.Source.CACHE
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// Staging day 2026-12-10, D3: a member hint that arrives while the join's own read is under way must still be read
class RoomMemberListFetcherSpiralTest {
    private val reads = AtomicInteger()
    private val firstReadStarted = CountDownLatch(1)
    private val firstReadMayEnd = CountDownLatch(1)
    private val room = FakeFfiRoom(getMembersNoSync = {
        if (reads.incrementAndGet() == 1) {
            firstReadStarted.countDown()
            firstReadMayEnd.await(5, TimeUnit.SECONDS)
        }
        FakeFfiRoomMembersIterator(emptyList())
    })
    private val fetcher = RoomMemberListFetcher(room, Dispatchers.Default)

    @Test
    fun `a fetch after the current one waits for the read under way, then reads again`() = runBlocking {
        withTimeout(5_000) {
            val first = async(Dispatchers.Default) { fetcher.fetchRoomMembers(source = CACHE) }
            firstReadStarted.await(5, TimeUnit.SECONDS)
            // Undispatched: it meets the read under way at once, never after it ended
            val after = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { fetcher.fetchRoomMembers(source = CACHE, afterCurrent = true) }
            assertThat(reads.get()).isEqualTo(1)
            firstReadMayEnd.countDown()
            first.await()
            after.await()
            assertThat(reads.get()).isEqualTo(2)
        }
    }

    @Test
    fun `a plain fetch during the read under way is skipped, as upstream's`() = runBlocking {
        withTimeout(5_000) {
            val first = async(Dispatchers.Default) { fetcher.fetchRoomMembers(source = CACHE) }
            firstReadStarted.await(5, TimeUnit.SECONDS)
            fetcher.fetchRoomMembers(source = CACHE)
            firstReadMayEnd.countDown()
            first.await()
            assertThat(reads.get()).isEqualTo(1)
        }
    }
}
