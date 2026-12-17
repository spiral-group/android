/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl.members

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.features.roomdetails.impl.spiral.FakePeoplePresence // AGENT-PLATFORM
import io.element.android.features.roommembermoderation.api.RoomMemberModerationState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.powerlevels.FakeRoomPermissions
import io.element.android.libraries.matrix.ui.spiral.PeoplePresence // AGENT-PLATFORM
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

@ExperimentalCoroutinesApi
class RoomMemberListPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `initial state is loading`() = runTest {
        val presenter = createPresenter()
        presenter.test {
            skipItems(1)
            val initialState = awaitItem()
            assertThat(initialState.filteredRoomMembers.isLoading()).isTrue()
            assertThat(initialState.searchQuery.text.toString()).isEmpty()
            assertThat(initialState.selectedSection).isEqualTo(SelectedSection.MEMBERS)
        }
    }

    @Test
    fun `hide banned section when there is no banned users`() = runTest {
        val allRoomMembers = aRoomMemberList()
        val noBannedMembers = allRoomMembers
            .filterNot { it.membership == RoomMembershipState.BAN }
            .toImmutableList()
        val room = createFakeJoinedRoom()
            .apply {
                givenRoomMembersState(RoomMembersState.Ready(allRoomMembers))
            }
        val presenter = createPresenter(
            joinedRoom = room,
            roomMemberModerationState = aRoomMemberModerationState(canBan = true),
        )
        presenter.test {
            skipItems(1)
            val loadedState = awaitItem()
            assertThat(loadedState.showBannedSection).isTrue()
            loadedState.eventSink(RoomMemberListEvent.ChangeSelectedSection(SelectedSection.BANNED))
            val bannedSectionState = awaitItem()
            assertThat(bannedSectionState.selectedSection).isEqualTo(SelectedSection.BANNED)
            // Now update the room members to have no banned users
            room.givenRoomMembersState(RoomMembersState.Ready(noBannedMembers))
            skipItems(1)
            val noBannedMembersState = awaitItem()
            assertThat(noBannedMembersState.showBannedSection).isFalse()
            skipItems(1)
            val finalState = awaitItem()
            assertThat(finalState.selectedSection).isEqualTo(SelectedSection.MEMBERS)
        }
    }

    @Test
    fun `member loading is done automatically on start, but is async`() = runTest {
        val room = createFakeJoinedRoom()
        val presenter = createPresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            val initialState = awaitItem()
            assertThat(initialState.filteredRoomMembers.isLoading()).isTrue()
            assertThat(initialState.searchQuery.text.toString()).isEmpty()
            room.givenRoomMembersState(RoomMembersState.Ready(aRoomMemberList()))
            // Skip items while the new members state is processed
            skipItems(2)
            val loadedState = awaitItem()
            val loadedRoomMembers = loadedState.filteredRoomMembers.dataOrNull()!!
            assertThat(loadedRoomMembers.joined).isNotEmpty()
            assertThat(loadedRoomMembers.banned).isNotEmpty()
            assertThat(loadedRoomMembers.invited).isNotEmpty()
            assertThat(loadedRoomMembers.isEmpty(SelectedSection.MEMBERS)).isFalse()
            assertThat(loadedRoomMembers.isEmpty(SelectedSection.BANNED)).isFalse()
        }
    }

    // AGENT-PLATFORM: A16-2 § 4.2
    @Test
    fun `a first read that failed with none cached is an error, and Retry reads again from the placeholders`() = runTest {
        var reads = 0
        val room = createFakeJoinedRoom(updateMembersResult = { reads++ })
        val presenter = createPresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            awaitItem()
            room.givenRoomMembersState(RoomMembersState.Error(failure = IllegalStateException("offline"), prevRoomMembers = null))
            val failed = expectLatest { it.filteredRoomMembers is AsyncData.Failure }
            assertThat(reads).isEqualTo(1)
            failed.eventSink(RoomMemberListEvent.Retry)
            val retrying = expectLatest { it.filteredRoomMembers.isLoading() }
            assertThat(retrying.filteredRoomMembers.dataOrNull()).isNull()
            assertThat(reads).isEqualTo(2)
            room.givenRoomMembersState(RoomMembersState.Ready(aRoomMemberList()))
            expectLatest { it.filteredRoomMembers.dataOrNull()?.joined?.isNotEmpty() == true }
            cancelAndIgnoreRemainingEvents()
        }
    }

    // AGENT-PLATFORM: A16-2 § 4.2, review finding 6
    @Test
    fun `a read that fails with members cached keeps them and says so`() = runTest {
        val room = createFakeJoinedRoom()
        val presenter = createPresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            awaitItem()
            room.givenRoomMembersState(RoomMembersState.Error(failure = IllegalStateException("offline"), prevRoomMembers = aRoomMemberList()))
            val state = expectLatest { it.snackbarMessage != null }
            assertThat(state.snackbarMessage?.messageResId).isEqualTo(CommonStrings.error_unknown)
            expectLatest { it.filteredRoomMembers.dataOrNull()?.joined?.isNotEmpty() == true }
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun app.cash.turbine.ReceiveTurbine<RoomMemberListState>.expectLatest(
        predicate: (RoomMemberListState) -> Boolean,
    ): RoomMemberListState {
        while (true) {
            val item = awaitItem()
            if (predicate(item)) return item
        }
    }

    @Test
    fun `search for something which is not found`() = runTest {
        val room = createFakeJoinedRoom().apply {
            givenRoomMembersState(RoomMembersState.Ready(aRoomMemberList()))
        }
        val presenter = createPresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            val loadedState = awaitItem()
            val loadedRoomMembers = loadedState.filteredRoomMembers.dataOrNull()!!
            assertThat(loadedRoomMembers.joined).isNotEmpty()
            assertThat(loadedRoomMembers.banned).isNotEmpty()
            assertThat(loadedRoomMembers.invited).isNotEmpty()
            assertThat(loadedRoomMembers.isEmpty(SelectedSection.MEMBERS)).isFalse()
            assertThat(loadedRoomMembers.isEmpty(SelectedSection.BANNED)).isFalse()
            loadedState.searchQuery.setTextAndPlaceCursorAtEnd("something")
            val searchQueryUpdatedState = awaitItem()
            assertThat(searchQueryUpdatedState.searchQuery.text).isEqualTo("something")
            val searchSearchResultDelivered = awaitItem()
            val emptyRoomMembers = searchSearchResultDelivered.filteredRoomMembers.dataOrNull()!!
            assertThat(emptyRoomMembers.joined).isEmpty()
            assertThat(emptyRoomMembers.banned).isEmpty()
            assertThat(emptyRoomMembers.invited).isEmpty()
            assertThat(emptyRoomMembers.isEmpty(SelectedSection.MEMBERS)).isTrue()
            assertThat(emptyRoomMembers.isEmpty(SelectedSection.BANNED)).isTrue()
        }
    }

    @Test
    fun `search for something which is found`() = runTest {
        val room = createFakeJoinedRoom().apply {
            givenRoomMembersState(RoomMembersState.Ready(aRoomMemberList()))
        }
        val presenter = createPresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            val loadedState = awaitItem()
            val loadedRoomMembers = loadedState.filteredRoomMembers.dataOrNull()!!
            assertThat(loadedRoomMembers.joined).isNotEmpty()
            assertThat(loadedRoomMembers.banned).isNotEmpty()
            assertThat(loadedRoomMembers.invited).isNotEmpty()
            assertThat(loadedRoomMembers.isEmpty(SelectedSection.MEMBERS)).isFalse()
            assertThat(loadedRoomMembers.isEmpty(SelectedSection.BANNED)).isFalse()
            loadedState.searchQuery.setTextAndPlaceCursorAtEnd("alice")
            val searchQueryUpdatedState = awaitItem()
            assertThat(searchQueryUpdatedState.searchQuery.text).isEqualTo("alice")
            val searchSearchResultDelivered = awaitItem()
            val emptyRoomMembers = searchSearchResultDelivered.filteredRoomMembers.dataOrNull()!!
            assertThat(emptyRoomMembers.joined).isNotEmpty()
            assertThat(emptyRoomMembers.banned).isEmpty()
            assertThat(emptyRoomMembers.invited).isEmpty()
            assertThat(emptyRoomMembers.isEmpty(SelectedSection.MEMBERS)).isFalse()
            assertThat(emptyRoomMembers.isEmpty(SelectedSection.BANNED)).isTrue()
        }
    }

    @Test
    fun `present - asynchronously sets canInvite when user has correct power level`() = runTest {
        val presenter = createPresenter()
        presenter.test {
            skipItems(1)
            val loadedState = awaitItem()
            assertThat(loadedState.canInvite).isTrue()
        }
    }

    @Test
    fun `present - asynchronously sets canInvite when user does not have correct power level`() = runTest {
        val presenter = createPresenter(
            joinedRoom = createFakeJoinedRoom(
                canInvite = false,
            )
        )
        presenter.test {
            val loadedState = awaitItem()
            assertThat(loadedState.canInvite).isFalse()
        }
    }

    // AGENT-PLATFORM: inviting from a direct chat makes a new room with its members, where the agent would come in without its grant
    @Test
    fun `present - a direct chat offers no Invite, as on iOS, with an agent or a person`() = runTest {
        for (other in listOf(UserId("@assistant-alice:server.org"), A_USER_ID_2)) {
            val room = createFakeJoinedRoom().apply {
                givenRoomInfo(aRoomInfo(joinedMembersCount = 2, isDm = true))
                givenRoomMembersState(RoomMembersState.Ready(listOf(aRoomMember(A_SESSION_ID), aRoomMember(other)).toImmutableList()))
            }
            createPresenter(joinedRoom = room).test {
                skipItems(1)
                assertThat(expectMostRecentItem().canInvite).isFalse()
            }
        }
    }

    // AGENT-PLATFORM: «People» lists people; this server's agents are in the Agents row (operator, 2026-12-04). Who joined and isn't a
    // person is what the room's member hint says (docs/DESIGNS/assistants-functional-members.md); an invited agent isn't hinted yet
    @Test
    fun `a group's People leave the hinted members out, and invited agents, and keep the banned`() = runTest {
        val server = SpiralEnvironment.SERVER_NAME
        val peer = UserId("@peer:$server")
        val unhinted = UserId("@assistant-old:$server")
        val room = createFakeJoinedRoom().apply {
            givenRoomInfo(aRoomInfo(joinedMembersCount = 5))
            givenRoomMembersState(
                RoomMembersState.Ready(
                    listOf(
                        aRoomMember(A_SESSION_ID),
                        aRoomMember(peer),
                        aRoomMember(UserId("@assistant-me:$server"), isServiceMember = true),
                        aRoomMember(UserId("@bridge:$server"), isServiceMember = true),
                        aRoomMember(unhinted),
                        aRoomMember(UserId("@agent-invited:$server"), membership = RoomMembershipState.INVITE),
                        aRoomMember(UserId("@agent-banned:$server"), membership = RoomMembershipState.BAN),
                    ).toImmutableList()
                )
            )
        }
        createPresenter(joinedRoom = room).test {
            skipItems(1)
            val members = expectMostRecentItem().filteredRoomMembers.dataOrNull()!!
            // An agent the hint doesn't name (an old room whose hint it couldn't write) is listed, as the room's name counts it
            assertThat(members.joined.map { it.roomMember.userId }).containsExactly(A_SESSION_ID, peer, unhinted)
            assertThat(members.invited).isEmpty()
            assertThat(members.banned.map { it.roomMember.userId }).containsExactly(UserId("@agent-banned:$server"))
        }
    }

    // AGENT-PLATFORM: an owner's chat with their agent is never hinted (the backend's «two people» rule), so it lists both; a direct chat
    // keeps its invited agent, as before the hint
    @Test
    fun `a direct chat with an agent lists both its members, and an invited agent`() = runTest {
        val agent = UserId("@assistant-me:${SpiralEnvironment.SERVER_NAME}")
        val invited = UserId("@agent-acme-1:${SpiralEnvironment.SERVER_NAME}")
        val room = createFakeJoinedRoom().apply {
            givenRoomInfo(aRoomInfo(joinedMembersCount = 2, isDm = true))
            givenRoomMembersState(
                RoomMembersState.Ready(
                    listOf(aRoomMember(A_SESSION_ID), aRoomMember(agent), aRoomMember(invited, membership = RoomMembershipState.INVITE)).toImmutableList()
                )
            )
        }
        createPresenter(joinedRoom = room).test {
            skipItems(1)
            val members = expectMostRecentItem().filteredRoomMembers.dataOrNull()!!
            assertThat(members.joined.map { it.roomMember.userId }).containsExactly(A_SESSION_ID, agent)
            assertThat(members.invited.map { it.roomMember.userId }).containsExactly(invited)
        }
    }

    // AGENT-PLATFORM: Alice and Bob's chat with Alice's assistant: the hint names the assistant, so People is the two of them
    @Test
    fun `a direct chat of two people leaves their hinted agent out`() = runTest {
        val agent = UserId("@assistant-me:${SpiralEnvironment.SERVER_NAME}")
        val room = createFakeJoinedRoom().apply {
            givenRoomInfo(aRoomInfo(joinedMembersCount = 3, isDm = true))
            givenRoomMembersState(
                RoomMembersState.Ready(
                    listOf(aRoomMember(A_SESSION_ID), aRoomMember(A_USER_ID_2), aRoomMember(agent, isServiceMember = true)).toImmutableList()
                )
            )
        }
        createPresenter(joinedRoom = room).test {
            skipItems(1)
            val members = expectMostRecentItem().filteredRoomMembers.dataOrNull()!!
            assertThat(members.joined.map { it.roomMember.userId }).containsExactly(A_SESSION_ID, A_USER_ID_2)
        }
    }

    @Test
    fun `present - RoomMemberSelected will open the moderation options`() = runTest {
        val presenter = createPresenter(
            roomMemberModerationState = aRoomMemberModerationState(canBan = true, canKick = true)
        )
        presenter.test {
            skipItems(1)
            awaitItem().eventSink(RoomMemberListEvent.RoomMemberSelected(anInvitedVictor()))
        }
    }

    @Test
    fun `call participants are shown first in joined members`() = runTest {
        val room = createFakeJoinedRoom().apply {
            givenRoomInfo(
                aRoomInfo(
                    joinedMembersCount = 5,
                    activeRoomCallParticipants = listOf(
                        aCarol().userId
                    ),
                )
            )
            givenRoomMembersState(RoomMembersState.Ready(aRoomMemberList()))
        }

        val presenter = createPresenter(joinedRoom = room)

        presenter.test {
            skipItems(1)

            val loadedState = awaitItem()
            val joined = loadedState.filteredRoomMembers.dataOrNull()!!.joined

            assertThat(joined.first().roomMember.userId)
                .isEqualTo(aCarol().userId)

            assertThat(joined.first().isInCall).isTrue()

            assertThat(joined.count { it.isInCall }).isEqualTo(1)
            assertThat(joined.drop(1).all { !it.isInCall }).isTrue()
        }
    }
}

private fun createFakeJoinedRoom(
    updateMembersResult: () -> Unit = { },
    canInvite: Boolean = true,
): FakeJoinedRoom {
    return FakeJoinedRoom(
        baseRoom = FakeBaseRoom(
            updateMembersResult = updateMembersResult,
            roomPermissions = FakeRoomPermissions(
                canInvite = canInvite,
            ),
        ).apply {
            // Needed to avoid discarding the loaded members as a partial and invalid result
            givenRoomInfo(aRoomInfo(joinedMembersCount = 2))
        }
    )
}

@ExperimentalCoroutinesApi
private fun TestScope.createPresenter(
    coroutineDispatchers: CoroutineDispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
    joinedRoom: JoinedRoom = createFakeJoinedRoom(),
    encryptedService: FakeEncryptionService = FakeEncryptionService(),
    roomMemberModerationState: RoomMemberModerationState = aRoomMemberModerationState(),
    peoplePresence: PeoplePresence = FakePeoplePresence(), // AGENT-PLATFORM
) = RoomMemberListPresenter(
    room = joinedRoom,
    coroutineDispatchers = coroutineDispatchers,
    roomMembersModerationPresenter = Presenter {
        roomMemberModerationState
    },
    encryptionService = encryptedService,
    snackbarDispatcher = SnackbarDispatcher(), // AGENT-PLATFORM
    peoplePresence = peoplePresence, // AGENT-PLATFORM
)
