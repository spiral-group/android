/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomMember
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** K4 review M1: a group's names follow the room, so one that comes after the call's roster replaces the fallback. */
class CallMembersTest {
    @Test
    fun `the room's members as known now, then as the server tells them`() = runTest {
        val room = FakeBaseRoom()
        room.givenRoomMembersState(RoomMembersState.Pending(persistentListOf(aRoomMember(UserId(ANNA), displayName = null))))
        room.givenUpdateMembersResult {}
        val client = FakeMatrixClient().apply { givenGetRoomResult(ROOM, room) }
        val members = MatrixCallMembers(FakeMatrixClientProvider { Result.success(client) })

        members.profiles(SessionId("@me:spiral.md"), ROOM).test {
            assertThat(awaitItem()).isEqualTo(mapOf(ANNA to MemberProfile(null, null)))
            room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(ANNA), displayName = "Anna", avatarUrl = "mxc://a"))))
            assertThat(awaitItem()).isEqualTo(mapOf(ANNA to MemberProfile("Anna", "mxc://a")))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a room that can't be opened gives nothing, and the screen names people by their ids`() = runTest {
        val members = MatrixCallMembers(FakeMatrixClientProvider { Result.success(FakeMatrixClient()) })

        members.profiles(SessionId("@me:spiral.md"), ROOM).test {
            awaitComplete()
        }
    }

    private companion object {
        const val ANNA = "@anna:spiral.md"
        val ROOM = RoomId("!room:spiral.md")
    }
}
