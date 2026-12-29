/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRoomRead
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.powerlevels.FakeRoomPermissions
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

private const val AGENT = "@assistant-a:spiral.md"

class MatrixAgentCenterRoomTest {
    private val members = persistentListOf(
        aRoomMember(UserId("@ann:spiral.md")),
        aRoomMember(UserId(AGENT), membership = RoomMembershipState.INVITE),
        aRoomMember(UserId("@left:spiral.md"), membership = RoomMembershipState.LEAVE),
    )

    @Test
    fun `the room says who is in it or invited, and whether I may remove others`() = runTest {
        lateinit var room: FakeBaseRoom
        room = FakeBaseRoom(
            roomPermissions = FakeRoomPermissions(canKick = true),
            updateMembersResult = { room.givenRoomMembersState(RoomMembersState.Ready(members)) },
        )
        assertThat(roomOf(room).read()).isEqualTo(AgentCenterRoomRead(listOf("@ann:spiral.md", AGENT), canKick = true))
    }

    @Test
    fun `members that can't be read are the ones the device keeps, and with none kept the room is unread, not empty`() = runTest {
        // As `RoomMemberListFetcher` goes: pending from the first moment, and what was kept, if only an empty list, in the error too
        fun failing(kept: ImmutableList<RoomMember>): FakeBaseRoom {
            lateinit var room: FakeBaseRoom
            room = FakeBaseRoom(
                updateMembersResult = {
                    room.givenRoomMembersState(RoomMembersState.Pending(persistentListOf()))
                    room.givenRoomMembersState(RoomMembersState.Pending(kept))
                    room.givenRoomMembersState(RoomMembersState.Error(AN_EXCEPTION, kept))
                },
            )
            return room
        }
        assertThat(roomOf(failing(kept = members)).read()).isEqualTo(AgentCenterRoomRead(listOf("@ann:spiral.md", AGENT), canKick = false))
        assertThat(roomOf(failing(kept = persistentListOf())).read()).isNull()
        assertThat(roomOf(null).read()).isNull()
    }

    @Test
    fun `my own client invites`() = runTest {
        val invited = mutableListOf<String>()
        val room = FakeJoinedRoom(inviteUserResult = {
            invited += it.value
            Result.success(Unit)
        })
        assertThat(roomOf(room).invite(AGENT)).isTrue()
        assertThat(invited).containsExactly(AGENT)
        assertThat(roomOf(FakeJoinedRoom(inviteUserResult = { Result.failure(AN_EXCEPTION) })).invite(AGENT)).isFalse()
        // Neither a room I am not in nor an id that isn't one asks anything
        assertThat(roomOf(null).invite(AGENT)).isFalse()
        assertThat(roomOf(room).invite("assistant")).isFalse()
        assertThat(invited).hasSize(1)
    }

    @Test
    fun `my own client kicks, with no reason`() = runTest {
        val kicked = mutableListOf<Pair<String, String?>>()
        val room = FakeJoinedRoom(kickUserResult = { user, reason ->
            kicked += user.value to reason
            Result.success(Unit)
        })
        assertThat(roomOf(room).kick(AGENT)).isEqualTo(AgentCenterAnswer.Kick(isOk = true))
        assertThat(kicked).containsExactly(AGENT to null)
    }

    /** Whether one already out counts as removed is Rust's to say. */
    @Test
    fun `a refused kick says how the agent stands to the room, or that nobody knows`() = runTest {
        val read = mutableListOf<String>()
        for (membership in RoomMembershipState.entries + null) {
            val room = FakeJoinedRoom(
                baseRoom = FakeBaseRoom(
                    spiral = FakeSpiralRoom(
                        membershipOfResult = { user ->
                            read += user.value
                            // Null: a membership that is none of Matrix's own
                            Result.success(membership)
                        }
                    )
                ),
                kickUserResult = { _, _ -> Result.failure(AN_EXCEPTION) },
            )
            assertThat(roomOf(room).kick(AGENT)).isEqualTo(AgentCenterAnswer.Kick(isOk = false, membership = membership))
        }
        assertThat(read.distinct()).containsExactly(AGENT)
        val unread = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(spiral = FakeSpiralRoom(membershipOfResult = { Result.failure(AN_EXCEPTION) })),
            kickUserResult = { _, _ -> Result.failure(AN_EXCEPTION) },
        )
        assertThat(roomOf(unread).kick(AGENT)).isEqualTo(AgentCenterAnswer.Kick(isOk = false))
        assertThat(roomOf(null).kick(AGENT)).isEqualTo(AgentCenterAnswer.Kick(isOk = false))
    }

    private fun roomOf(room: BaseRoom?) = MatrixAgentCenterRoom(FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }, A_ROOM_ID)
}
