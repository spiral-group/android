/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.invitepeople.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.accountKinds
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.awaitLastSequentialItem
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** Invite's suggestions are people only, as Rust answers it (`spiral_account_kind`), whatever an id looks like. */
class SpiralInviteSuggestionsTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `a suggestion Rust calls a bridge, a service or an agent is left out`() = runTest {
        val others = listOf("@olena:server.org", "@frank:server.org", "@news:server.org", "@telegram_fan:server.org", "@shop:server.org")
            .map(::UserId)
        val kinds = accountKinds(
            "@olena:server.org" to SpiralAccountKind.BRIDGE,
            "@news:server.org" to SpiralAccountKind.SERVICE,
            "@shop:server.org" to SpiralAccountKind.AGENT,
        )
        val client = FakeMatrixClient(sessionId = A_USER_ID, spiral = FakeSpiralClient(accountKindResult = kinds))
        others.reversed().forEachIndexed { index, userId ->
            val roomId = RoomId("!dm$index:server.org")
            client.trackRecentlyVisitedRoom(roomId)
            client.givenGetRoomResult(
                roomId,
                FakeBaseRoom(
                    sessionId = A_USER_ID,
                    roomId = roomId,
                    initialRoomInfo = aRoomInfo(id = roomId, isDm = true, activeMembersCount = 2, currentUserMembership = CurrentUserMembership.JOINED),
                    getDirectRoomMemberResult = { aRoomMember(userId = userId) },
                ),
            )
        }
        createDefaultInvitePeoplePresenter(
            matrixClient = client,
            roomMembersState = RoomMembersState.Ready(persistentListOf()),
            coroutineDispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
        ).test {
            val state = awaitLastSequentialItem() as DefaultInvitePeopleState
            assertThat(state.suggestions.map { it.matrixUser.userId.value }).containsExactly("@frank:server.org", "@telegram_fan:server.org").inOrder()
        }
    }
}
