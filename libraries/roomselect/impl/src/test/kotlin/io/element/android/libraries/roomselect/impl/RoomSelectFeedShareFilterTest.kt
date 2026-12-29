/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.roomselect.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.accountKinds
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import io.element.android.libraries.roomselect.api.RoomSelectMode
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** W12 § 6.10: a feed post is shared into Spiral chats only, never one with a hero Rust calls a bridge's bot or puppet. */
class RoomSelectFeedShareFilterTest {
    private fun info(vararg heroes: String) = aRoomInfo(heroes = heroes.map { MatrixUser(UserId(it)) })

    @Test
    fun `a chat with a hero Rust calls a bridge isn't offered, any other is`() {
        val kinds = accountKinds(
            "@puppet:spiral.md" to SpiralAccountKind.BRIDGE,
            "@assistant-ann:spiral.md" to SpiralAccountKind.ASSISTANT,
            "@spiral:spiral.md" to SpiralAccountKind.SERVICE,
        )
        assertThat(RoomSelectFilter.FeedShare.accepts(info("@bob:spiral.md", "@carol:spiral.md"), kinds)).isTrue()
        assertThat(RoomSelectFilter.FeedShare.accepts(info(), kinds)).isTrue()
        assertThat(RoomSelectFilter.FeedShare.accepts(info("@bob:spiral.md", "@puppet:spiral.md"), kinds)).isFalse()
        // Only a bridge keeps a post out: an agent or Spiral's own account doesn't
        assertThat(RoomSelectFilter.FeedShare.accepts(info("@assistant-ann:spiral.md", "@spiral:spiral.md"), kinds)).isTrue()
    }

    @Test
    fun `an id shaped like a bridge's is whatever Rust says it is`() {
        // Another server's `@telegram_…` is a person to Rust (the namespaces are our server's): the server still checks every member
        assertThat(RoomSelectFilter.FeedShare.accepts(info("@telegram_12345:other.org"), accountKinds())).isTrue()
    }

    @Test
    fun `the share picker's rooms are filtered with the session's own answer`() = runTest {
        val bridged = aRoomSummary(aRoomInfo(id = RoomId("!bridged:spiral.md"), heroes = listOf(MatrixUser(UserId("@olena:spiral.md")))))
        val plain = aRoomSummary(aRoomInfo(id = RoomId("!plain:spiral.md"), heroes = listOf(MatrixUser(UserId("@frank:spiral.md")))))
        val client = FakeMatrixClient(
            roomListService = FakeRoomListService(createRoomListLambda = { FakeDynamicRoomList(summaries = MutableStateFlow(listOf(bridged, plain))) }),
            spiral = FakeSpiralClient(accountKindResult = accountKinds("@olena:spiral.md" to SpiralAccountKind.BRIDGE)),
        )
        val dataSource = RoomSelectSearchDataSource(
            coroutineScope = backgroundScope,
            client = client,
            mode = RoomSelectMode.Spiral(titleRes = 0, confirmRes = 0, filter = RoomSelectFilter.FeedShare),
            coroutineDispatchers = testCoroutineDispatchers(),
        )
        assertThat(dataSource.rooms.first().allRooms.map { it.roomId }).containsExactly(plain.roomId)
    }
}
