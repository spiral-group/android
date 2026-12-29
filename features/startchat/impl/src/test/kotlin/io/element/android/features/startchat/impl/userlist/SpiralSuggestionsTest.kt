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
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.accountKinds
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
        val kinds = accountKinds(
            "@assistant-me:spiral.md" to SpiralAccountKind.ASSISTANT,
            "@telegram_1:spiral.md" to SpiralAccountKind.BRIDGE,
            "@spiral:spiral.md" to SpiralAccountKind.SERVICE,
            "@agent-x:spiral.md" to SpiralAccountKind.AGENT,
        )
        assertThat(suggestions(others, kinds)).containsExactly(
            "@bob:spiral.md",
            "@carol:spiral.md",
            "@dan:spiral.md",
            "@eve:spiral.md",
            "@frank:spiral.md",
        ).inOrder()
    }

    @Test
    fun `present - who is a person is Rust's answer, whatever the id looks like`() = runTest {
        val others = listOf("@olena:spiral.md", "@telegram_fan:spiral.md", "@telegrambot:other.org").map(::UserId)
        val kinds = accountKinds("@olena:spiral.md" to SpiralAccountKind.BRIDGE)
        assertThat(suggestions(others, kinds)).containsExactly("@telegram_fan:spiral.md", "@telegrambot:other.org").inOrder()
    }

    /** The suggestions Start chat shows when [others] are the direct chats, the most recent first. */
    private suspend fun suggestions(others: List<UserId>, accountKind: (String) -> SpiralAccountKind): List<String> {
        val client = FakeMatrixClient(SessionId("@me:spiral.md"), spiral = FakeSpiralClient(accountKindResult = accountKind))
        others.reversed().forEachIndexed { index, userId ->
            val roomId = RoomId("!room$index:spiral.md")
            client.givenGetRoomResult(roomId, aDm(userId))
            client.trackRecentlyVisitedRoom(roomId)
        }
        var shown: List<String> = emptyList()
        DefaultUserListPresenter(
            UserListPresenterArgs(selectionMode = SelectionMode.Single),
            FakeUserRepository(),
            UserListDataStore(),
            client,
        ).test {
            shown = awaitLastSequentialItem().recentDirectRooms.map { it.matrixUser.userId.value }
        }
        return shown
    }

    private fun aDm(userId: UserId) = FakeBaseRoom(
        getDirectRoomMemberResult = { aRoomMember(userId = userId) },
        initialRoomInfo = aRoomInfo(isDm = true, currentUserMembership = CurrentUserMembership.JOINED),
    )
}
