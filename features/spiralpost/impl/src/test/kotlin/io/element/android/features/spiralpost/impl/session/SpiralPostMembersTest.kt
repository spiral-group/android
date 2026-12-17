/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.spiralpost.impl.session

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.test.media.FakeMatrixMediaLoader
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomMember
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Test

/** A post's room roster, as [SpiralPostMembers] loads it. */
class SpiralPostMembersTest {
    private val me = aRoomMember(UserId("@me:server.org"))
    private val bob = aRoomMember(UserId("@bob:server.org"))

    @Test
    fun `a roster load that failed is asked for again by the next read, and no more once it lands`() = runTest {
        var updates = 0
        val room = FakeBaseRoom(roomCoroutineScope = backgroundScope)
        room.givenUpdateMembersResult {
            updates++
            // Offline twice, then the roster comes
            room.givenRoomMembersState(
                if (updates < 3) {
                    RoomMembersState.Error(IllegalStateException("offline"), persistentListOf(me))
                } else {
                    RoomMembersState.Ready(persistentListOf(me, bob))
                }
            )
        }
        val members = SpiralPostMembers(FakeMatrixMediaLoader(), testTimeSource)

        assertThat(members.loadedPayload(room)).isNull()
        assertThat(updates).isEqualTo(1)
        // A failure isn't the room's roster: the next read loads it again rather than answer from the failed load
        assertThat(members.loadedPayload(room)).isNull()
        assertThat(updates).isEqualTo(2)
        assertThat(members.loadedPayload(room)).isNotNull()
        assertThat(updates).isEqualTo(3)
        members.loadedPayload(room)
        assertThat(updates).isEqualTo(3)
    }

    @Test
    fun `a roster that lands after a read said none is told once, even as the person already in hand`() = runTest {
        val room = FakeBaseRoom(roomCoroutineScope = backgroundScope)
        room.givenRoomMembersState(RoomMembersState.Error(IllegalStateException("offline"), persistentListOf(me)))
        // The load is asked for and is slower than the read waits
        room.givenUpdateMembersResult { room.givenRoomMembersState(RoomMembersState.Pending(persistentListOf(me))) }
        val members = SpiralPostMembers(FakeMatrixMediaLoader(), testTimeSource)
        assertThat(members.loadedPayload(room)).isNull()
        members.changes(room) { true }.test {
            expectNoEvents()
            // A room of one: the same person as in hand
            room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(me)))
            assertThat(awaitItem()).contains("@me:server.org")
            expectNoEvents()
        }
    }

    @Test
    fun `a roster that landed before the post listened is told too`() = runTest {
        val room = FakeBaseRoom(roomCoroutineScope = backgroundScope)
        room.givenRoomMembersState(RoomMembersState.Error(IllegalStateException("offline"), persistentListOf(me)))
        room.givenUpdateMembersResult { room.givenRoomMembersState(RoomMembersState.Pending(persistentListOf(me))) }
        val members = SpiralPostMembers(FakeMatrixMediaLoader(), testTimeSource)
        assertThat(members.loadedPayload(room)).isNull()
        room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(me, bob)))
        runCurrent()
        members.changes(room) { true }.test {
            assertThat(awaitItem()).contains("@bob:server.org")
            expectNoEvents()
        }
    }

    @Test
    fun `a roster in hand from the start tells nothing until the people change`() = runTest {
        val room = FakeBaseRoom(roomCoroutineScope = backgroundScope)
        room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(me, bob)))
        val members = SpiralPostMembers(FakeMatrixMediaLoader(), testTimeSource)
        assertThat(members.loadedPayload(room)).isNotNull()
        members.changes(room) { true }.test { expectNoEvents() }
    }

    @Test
    fun `a roster that lands as a change of the people is told once, not twice`() = runTest {
        val room = FakeBaseRoom(roomCoroutineScope = backgroundScope)
        room.givenRoomMembersState(RoomMembersState.Error(IllegalStateException("offline"), persistentListOf(me)))
        room.givenUpdateMembersResult { room.givenRoomMembersState(RoomMembersState.Pending(persistentListOf(me))) }
        val members = SpiralPostMembers(FakeMatrixMediaLoader(), testTimeSource)
        assertThat(members.loadedPayload(room)).isNull()
        members.changes(room) { true }.test {
            expectNoEvents()
            room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(me, bob)))
            assertThat(awaitItem()).contains("@bob:server.org")
            expectNoEvents()
        }
    }

    @Test
    fun `a roster that lands while the post isn't live is still owed to it when it is`() = runTest {
        val room = FakeBaseRoom(roomCoroutineScope = backgroundScope)
        room.givenRoomMembersState(RoomMembersState.Error(IllegalStateException("offline"), persistentListOf(me)))
        room.givenUpdateMembersResult { room.givenRoomMembersState(RoomMembersState.Pending(persistentListOf(me))) }
        val members = SpiralPostMembers(FakeMatrixMediaLoader(), testTimeSource)
        assertThat(members.loadedPayload(room)).isNull()
        members.changes(room) { false }.test {
            room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(me, bob)))
            runCurrent()
            expectNoEvents()
        }
        members.changes(room) { true }.test {
            assertThat(awaitItem()).contains("@bob:server.org")
            expectNoEvents()
        }
    }
}
