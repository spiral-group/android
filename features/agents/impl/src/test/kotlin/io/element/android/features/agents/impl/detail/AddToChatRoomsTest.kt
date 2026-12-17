/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.test.AN_AGENT_USER_ID
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.tombstone.SuccessorRoom
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import org.junit.Test

/** The chats an agent can be added to (W5 § 4): the same rule decides the picker's rooms and whether it opens. */
class AddToChatRoomsTest {
    private val filter = RoomSelectFilter.AddAgent(AN_AGENT_USER_ID, excludedRoomIds = setOf(RoomId("!in:spiral.md")))

    @Test
    fun `a group the agent isn't in is offered`() {
        assertThat(filter.accepts(aRoomInfo(id = RoomId("!group:spiral.md"), activeMembersCount = 3))).isTrue()
        // A direct chat that grew past two
        assertThat(filter.accepts(aRoomInfo(isDirect = true, activeMembersCount = 3))).isTrue()
    }

    @Test
    fun `a chat of two, one it is in, one with it among the heroes, and a replaced one are not`() {
        assertThat(filter.accepts(aRoomInfo(isDirect = true, activeMembersCount = 2))).isFalse()
        assertThat(filter.accepts(aRoomInfo(id = RoomId("!in:spiral.md"), activeMembersCount = 3))).isFalse()
        assertThat(filter.accepts(aRoomInfo(activeMembersCount = 3, heroes = listOf(MatrixUser(AN_AGENT_USER_ID))))).isFalse()
        assertThat(filter.accepts(aRoomInfo(activeMembersCount = 3, successorRoom = SuccessorRoom(RoomId("!next:spiral.md"), null)))).isFalse()
    }

    @Test
    fun `only joined rooms that aren't spaces count, as in upstream's picker`() {
        val invited = aRoomSummary(info = aRoomInfo(activeMembersCount = 3, currentUserMembership = CurrentUserMembership.INVITED))
        val space = aRoomSummary(info = aRoomInfo(activeMembersCount = 3, isSpace = true))
        assertThat(filter.offers(listOf(invited, space))).isFalse()
        assertThat(filter.offers(listOf(invited, space, aRoomSummary(info = aRoomInfo(activeMembersCount = 3))))).isTrue()
    }
}
