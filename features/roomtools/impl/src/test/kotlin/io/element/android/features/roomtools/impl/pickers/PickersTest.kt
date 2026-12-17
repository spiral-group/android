/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.pickers

import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.libraries.agents.api.tools.CatalogLanguage
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.tests.testutils.test
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.Locale

class PickersTest {
    @Test
    fun `people to choose are joined, invited or knocking, without any agent of this server, by name`() {
        val members = listOf(
            aRoomMember(UserId("@zoe:matrix.org"), displayName = "zoe"),
            aRoomMember(UserId("@assistant-nova:matrix.org"), displayName = "Nova"),
            aRoomMember(UserId("@agent-x:other.org"), displayName = "Other server's agent"),
            aRoomMember(UserId("@bob:matrix.org"), displayName = null, membership = RoomMembershipState.KNOCK),
            aRoomMember(UserId("@gone:matrix.org"), displayName = "Gone", membership = RoomMembershipState.LEAVE),
            aRoomMember(UserId("@Al:matrix.org"), displayName = "Al", membership = RoomMembershipState.INVITE),
        )

        val people = pickable(members, ownUserId = "@me:matrix.org")

        assertThat(people.map { it.name }).containsExactly("Al", "bob:matrix.org", "Other server's agent", "zoe").inOrder()
        assertThat(people.filter { matches(it, "ZO") }.map { it.userId }).containsExactly("@zoe:matrix.org")
        assertThat(people.filter { matches(it, "other.org") }).hasSize(1)
    }

    @Test
    fun `the chat's own picker draws the members it already holds at once, with no spinner first`() = runTest {
        val room = FakeBaseRoom(roomId = A_ROOM_ID).apply {
            givenUpdateMembersResult {}
            givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId("@zoe:matrix.org"), displayName = "zoe"))))
        }
        MemberPickerPresenter(ToolsRoom.of(room), preselected = emptyList(), onDone = {}).test {
            assertThat(awaitItem().rows?.map { it.name }).containsExactly("zoe")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `languages are suggested from the selection and the phone, one per spoken language, and searched in any of their names`() {
        val catalog = listOf("de", "en", "pt-BR", "uk", "zh-Hans").map { CatalogLanguage(it, it) }

        val (suggested, rest) = lists(catalog, query = "", selected = "uk", phone = listOf("pt-PT", "en-GB", "en-US"), locale = Locale.ENGLISH)

        assertThat(suggested.map { it.code }).containsExactly("uk", "pt-BR", "en").inOrder()
        assertThat(rest.map { it.code }).containsExactly("zh-Hans", "de").inOrder()
        val (none, found) = lists(catalog, query = "укр", selected = null, phone = emptyList(), locale = Locale.ENGLISH)
        assertThat(none).isEmpty()
        assertThat(found.map { it.code }).containsExactly("uk")
    }
}
