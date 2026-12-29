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
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.powerlevels.RoomPowerLevels
import io.element.android.libraries.matrix.api.room.tombstone.SuccessorRoom
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.room.defaultRoomPowerLevelValues
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import kotlinx.collections.immutable.persistentMapOf
import org.junit.Test

/** Rust's answer about the person's right to invite, as `RoomInfoMapper` carries it. */
private fun levels(canOwnUserInvite: Boolean) = RoomPowerLevels(defaultRoomPowerLevelValues(), persistentMapOf(), canOwnUserInvite)

/** A room the person may invite into, unless the test says otherwise. */
private fun room(
    id: RoomId = RoomId("!group:spiral.md"),
    activeMembersCount: Long = 3,
    canOwnUserInvite: Boolean? = true,
    isDirect: Boolean = false,
    isSpace: Boolean = false,
    currentUserMembership: CurrentUserMembership = CurrentUserMembership.JOINED,
    heroes: List<MatrixUser> = emptyList(),
    successorRoom: SuccessorRoom? = null,
): RoomInfo = aRoomInfo(
    id = id,
    activeMembersCount = activeMembersCount,
    roomPowerLevels = canOwnUserInvite?.let(::levels),
    isDirect = isDirect,
    isSpace = isSpace,
    currentUserMembership = currentUserMembership,
    heroes = heroes,
    successorRoom = successorRoom,
)

/** The chats an agent can be added to (W5 § 4): the same rule decides the picker's rooms and whether it opens. */
class AddToChatRoomsTest {
    private val filter = RoomSelectFilter.AddAgent(AN_AGENT_USER_ID, excludedRoomIds = setOf(RoomId("!in:spiral.md")))

    @Test
    fun `a group the agent isn't in is offered`() {
        assertThat(filter.accepts(room())).isTrue()
        // A direct chat that grew past two
        assertThat(filter.accepts(room(isDirect = true))).isTrue()
    }

    @Test
    fun `a chat of two, one it is in, one with it among the heroes, and a replaced one are not`() {
        assertThat(filter.accepts(room(isDirect = true, activeMembersCount = 2))).isFalse()
        assertThat(filter.accepts(room(id = RoomId("!in:spiral.md")))).isFalse()
        assertThat(filter.accepts(room(heroes = listOf(MatrixUser(AN_AGENT_USER_ID))))).isFalse()
        assertThat(filter.accepts(room(successorRoom = SuccessorRoom(RoomId("!next:spiral.md"), null)))).isFalse()
    }

    @Test
    fun `a group the person may not invite into is not offered, nor one whose power levels aren't known`() {
        assertThat(filter.accepts(room(canOwnUserInvite = false))).isFalse()
        assertThat(filter.accepts(room(canOwnUserInvite = null))).isFalse()
    }

    @Test
    fun `only joined rooms that aren't spaces count, as in upstream's picker`() {
        val invited = aRoomSummary(info = room(currentUserMembership = CurrentUserMembership.INVITED))
        val space = aRoomSummary(info = room(isSpace = true))
        assertThat(filter.offer(listOf(invited, space))).isEqualTo(AddToChatOffer.None)
        assertThat(filter.offer(listOf(invited, space, aRoomSummary(info = room())))).isEqualTo(AddToChatOffer.Rooms)
    }

    @Test
    fun `groups where the person may not invite say so, and only when no chat is offered`() {
        val closed = aRoomSummary(info = room(id = RoomId("!closed:spiral.md"), canOwnUserInvite = false))
        val unknown = aRoomSummary(info = room(id = RoomId("!unknown:spiral.md"), canOwnUserInvite = null))
        assertThat(filter.offer(listOf(closed, unknown))).isEqualTo(AddToChatOffer.NoneMayInvite)
        assertThat(filter.offer(listOf(closed, aRoomSummary(info = room())))).isEqualTo(AddToChatOffer.Rooms)
        // A chat of two the person may not invite into isn't a group they're kept out of
        val pair = aRoomSummary(info = room(isDirect = true, activeMembersCount = 2, canOwnUserInvite = false))
        assertThat(filter.offer(listOf(pair))).isEqualTo(AddToChatOffer.None)
        assertThat(filter.offer(emptyList())).isEqualTo(AddToChatOffer.None)
    }

    @Test
    fun `a group the person may invite into that has the agent already rules the no-invite line out`() {
        // The person admins «Family», the agent is in it; in «Book club» they may not invite
        val family = aRoomSummary(info = room(id = RoomId("!in:spiral.md"), canOwnUserInvite = true))
        val bookClub = aRoomSummary(info = room(id = RoomId("!club:spiral.md"), canOwnUserInvite = false))
        assertThat(filter.offer(listOf(family, bookClub))).isEqualTo(AddToChatOffer.None)
        val withTheAgent = aRoomSummary(info = room(id = RoomId("!hero:spiral.md"), heroes = listOf(MatrixUser(AN_AGENT_USER_ID))))
        assertThat(filter.offer(listOf(withTheAgent, bookClub))).isEqualTo(AddToChatOffer.None)
        // A replaced group isn't one of the person's group chats any more
        val replaced = aRoomSummary(info = room(id = RoomId("!old:spiral.md"), successorRoom = SuccessorRoom(RoomId("!next:spiral.md"), null)))
        assertThat(filter.offer(listOf(replaced, bookClub))).isEqualTo(AddToChatOffer.NoneMayInvite)
    }
}
