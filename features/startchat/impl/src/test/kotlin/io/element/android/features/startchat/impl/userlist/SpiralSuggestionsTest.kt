/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.startchat.impl.userlist

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.usersearch.test.FakeUserRepository
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.awaitLastSequentialItem
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class SpiralSuggestionsTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `present - the suggestions are people, as many as there are places`() = runTest {
        val others = listOf("@assistant-me", "@bob", "@telegram_1", "@carol", "@spiral", "@dan", "@eve", "@agent-x", "@frank", "@grace")
            .map { UserId("$it:spiral.md") }
        val client = FakeMatrixClient(SessionId("@me:spiral.md"))
        others.reversed().forEachIndexed { index, userId ->
            val roomId = RoomId("!room$index:spiral.md")
            client.givenGetRoomResult(roomId, aDm(userId))
            client.trackRecentlyVisitedRoom(roomId)
        }
        DefaultUserListPresenter(
            UserListPresenterArgs(selectionMode = SelectionMode.Single),
            FakeUserRepository(),
            UserListDataStore(),
            client,
        ).test {
            assertThat(awaitLastSequentialItem().recentDirectRooms.map { it.matrixUser.userId.value }).containsExactly(
                "@bob:spiral.md",
                "@carol:spiral.md",
                "@dan:spiral.md",
                "@eve:spiral.md",
                "@frank:spiral.md",
            ).inOrder()
        }
    }

    private fun aDm(userId: UserId) = FakeBaseRoom(
        getDirectRoomMemberResult = { aRoomMember(userId = userId) },
        initialRoomInfo = aRoomInfo(isDm = true, currentUserMembership = CurrentUserMembership.JOINED),
    )
}
