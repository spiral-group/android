/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.common

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The chat's tools tell the store which agents the room shows joined (G1), so a just-added agent's join ends its catalog's wait. */
class RoomAgentsWatchTest {
    private val server = A_SESSION_ID.value.substringAfter(':')
    private val nova = UserId("@assistant-nova:$server")
    private val atlas = UserId("@agent-atlas:$server")

    @Test
    fun `the joined agents of the person's own server, and nobody else`() {
        val members = persistentListOf(
            aRoomMember(A_SESSION_ID),
            aRoomMember(nova),
            aRoomMember(atlas, membership = RoomMembershipState.INVITE),
            aRoomMember(UserId("@assistant-x:elsewhere.org")),
        )
        assertThat(joinedAgents(RoomMembersState.Ready(members), A_SESSION_ID)).containsExactly(nova)
    }

    @Test
    fun `a member list not read yet says nothing`() {
        assertThat(joinedAgents(RoomMembersState.Unknown, A_SESSION_ID)).isNull()
        assertThat(joinedAgents(RoomMembersState.Pending(persistentListOf(aRoomMember(nova))), A_SESSION_ID)).isNull()
        assertThat(joinedAgents(RoomMembersState.Ready(persistentListOf()), A_SESSION_ID)).isNull()
    }

    @Test
    fun `the room's agents go to the store as they change, and the list is read again when the joined count moves`() = runTest {
        var updates = 0
        val room = FakeBaseRoom().apply { givenUpdateMembersResult { updates++ } }
        val store = FakeAgentsStore()
        val watch = backgroundScope.launch { publishRoomAgents(room, store) }
        runCurrent()
        assertThat(updates).isEqualTo(1)
        assertThat(store.roomAgents).isEmpty()

        room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(A_SESSION_ID))))
        runCurrent()
        room.givenRoomInfo(aRoomInfo(joinedMembersCount = 2))
        room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(nova))))
        runCurrent()
        // The same agents again change nothing
        room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(nova))))
        runCurrent()

        assertThat(updates).isEqualTo(2)
        assertThat(store.roomAgents).containsExactly(
            RoomId(A_ROOM_ID.value) to emptySet<UserId>(),
            RoomId(A_ROOM_ID.value) to setOf(nova),
        ).inOrder()
        watch.cancel()
    }
}
