/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.home.impl.spiral

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.roomlist.aLeaveRoomState
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.home.impl.search.GlobalSearchTarget
import io.element.android.features.home.impl.search.RoomListSearchEvent
import io.element.android.features.home.impl.search.aGlobalSearchState
import io.element.android.features.home.impl.search.aRoomListSearchState
import io.element.android.features.home.impl.spiral.chats.createChatsPresenter
import io.element.android.features.home.impl.spiral.people.ChatsPeopleSearch
import io.element.android.features.home.impl.spiral.people.PeopleSection
import io.element.android.features.home.impl.spiral.people.aChatsPeopleSearch
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.features.hometabs.api.HomeTabSelector
import io.element.android.features.hometabs.test.FakeHomeTabContribution
import io.element.android.features.hometabs.test.FakeHomeTabSelector
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteEvent
import io.element.android.features.invite.api.acceptdecline.anAcceptDeclineInviteState
import io.element.android.features.invite.test.InMemorySeenInvitesStore
import io.element.android.features.leaveroom.api.LeaveRoomEvent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.AN_AVATAR_URL
import io.element.android.libraries.matrix.test.A_USER_NAME
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.usersearch.test.FakePeopleDirectory
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.awaitLastSequentialItem
import io.element.android.tests.testutils.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class SpiralHomePresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `present - Chats is there without another tab, with its button`() = runTest {
        createSpiralHomePresenter().test {
            val state = awaitLastSequentialItem()
            assertThat(state.selectedTab).isEqualTo(HomeTab.Chats)
            assertThat(state.tabs.map { it.tab }).containsExactly(HomeTab.Chats)
            assertThat(state.tabs.single().fab?.route).isEqualTo(HomeRoute.StartChat)
            assertThat(state.tabs.single().badgeCount).isEqualTo(0)
            assertThat(state.isSearchActive).isFalse()
            assertThat(state.chatsState.isRecoveryBannerDismissed).isFalse()
        }
    }

    @Test
    fun `present - the tabs are in the order of the bar, with their buttons`() = runTest {
        val fab = HomeTabFab(icon = 1, label = 2, route = HomeRoute.StartChat)
        createSpiralHomePresenter(
            contributions = setOf(
                FakeHomeTabContribution(HomeTab.Settings),
                FakeHomeTabContribution(HomeTab.Agents),
                FakeHomeTabContribution(HomeTab.Feed, fab = fab),
            ),
        ).test {
            val state = awaitItem()
            assertThat(state.tabs.map { it.tab }).containsExactly(HomeTab.Chats, HomeTab.Feed, HomeTab.Agents, HomeTab.Settings).inOrder()
            assertThat(state.tabs.map { it.fab }).containsExactly(state.tabs.first().fab, fab, null, null).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - a tab that isn't available isn't in the bar, and one that is stands between Feed and Agents`() = runTest {
        suspend fun tabs(isAvailable: Boolean): List<HomeTab> {
            var tabs = emptyList<HomeTab>()
            createSpiralHomePresenter(
                contributions = setOf(
                    FakeHomeTabContribution(HomeTab.Agents),
                    FakeHomeTabContribution(HomeTab.Calls, initialBadgeCount = 2, isAvailable = isAvailable),
                    FakeHomeTabContribution(HomeTab.Feed),
                ),
            ).test { tabs = awaitLastSequentialItem().tabs.map { it.tab } }
            return tabs
        }
        assertThat(tabs(isAvailable = false)).containsExactly(HomeTab.Chats, HomeTab.Feed, HomeTab.Agents).inOrder()
        assertThat(tabs(isAvailable = true)).containsExactly(HomeTab.Chats, HomeTab.Feed, HomeTab.Calls, HomeTab.Agents).inOrder()
    }

    @Test
    fun `present - each tab has its badge, and one that is not known yet holds no other`() = runTest {
        val agents = FakeHomeTabContribution(HomeTab.Agents)
        val rooms = MutableStateFlow<List<RoomSummary>>(emptyList())
        createSpiralHomePresenter(
            contributions = setOf(agents, NeverKnownTab),
            chatsBadge = aChatsBadge(rooms),
        ).test {
            assertThat(awaitLastSequentialItem().badges()).containsExactly(HomeTab.Chats, 0, HomeTab.Feed, 0, HomeTab.Agents, 0)
            agents.badgeCount.value = 3
            assertThat(awaitItem().badges()).containsExactly(HomeTab.Chats, 0, HomeTab.Feed, 0, HomeTab.Agents, 3)
            rooms.value = listOf(aRoomSummary(currentUserMembership = CurrentUserMembership.INVITED))
            assertThat(awaitItem().badges()).containsExactly(HomeTab.Chats, 1, HomeTab.Feed, 0, HomeTab.Agents, 3)
        }
    }

    @Test
    fun `present - the person is the session's, refreshed once`() = runTest {
        val client = FakeMatrixClient(userDisplayName = null, userAvatarUrl = null)
        client.givenGetProfileResult(client.sessionId, Result.success(MatrixUser(client.sessionId, A_USER_NAME, AN_AVATAR_URL)))
        createSpiralHomePresenter(client = client).test {
            assertThat(awaitItem().currentUser).isEqualTo(MatrixUser(client.sessionId, null, null))
            assertThat(awaitLastSequentialItem().currentUser).isEqualTo(MatrixUser(client.sessionId, A_USER_NAME, AN_AVATAR_URL))
        }
    }

    @Test
    fun `present - a tap selects a tab, a second one only asks its root to scroll, and back is Chats`() = runTest {
        val selector = FakeHomeTabSelector()
        createSpiralHomePresenter(tabSelector = selector, contributions = setOf(FakeHomeTabContribution(HomeTab.Settings))).test {
            val state = awaitLastSequentialItem()
            state.eventSink(SpiralHomeEvent.TabClick(HomeTab.Settings))
            assertThat(awaitItem().selectedTab).isEqualTo(HomeTab.Settings)
            state.eventSink(SpiralHomeEvent.TabClick(HomeTab.Settings))
            runCurrent()
            expectNoEvents()
            state.eventSink(SpiralHomeEvent.BackToChats)
            assertThat(awaitItem().selectedTab).isEqualTo(HomeTab.Chats)
        }
    }

    @Test
    fun `present - the snackbar is shown`() = runTest {
        val snackbarDispatcher = SnackbarDispatcher()
        createSpiralHomePresenter(snackbarDispatcher = snackbarDispatcher).test {
            assertThat(awaitLastSequentialItem().snackbarMessage).isNull()
            val message = SnackbarMessage(CommonStrings.common_verification_complete)
            snackbarDispatcher.post(message)
            assertThat(awaitItem().snackbarMessage).isEqualTo(message)
        }
    }

    @Test
    fun `present - the list's events reach it, and a dismissed recovery banner is remembered`() = runTest {
        val events = EventsRecorder<RoomListEvent>()
        createSpiralHomePresenter(roomListState = aRoomListState(eventSink = events)).test {
            val state = awaitLastSequentialItem()
            state.roomListState.eventSink(RoomListEvent.HideContextMenu)
            runCurrent()
            expectNoEvents()
            state.roomListState.eventSink(RoomListEvent.DismissBanner)
            assertThat(awaitItem().chatsState.isRecoveryBannerDismissed).isTrue()
            events.assertList(listOf(RoomListEvent.HideContextMenu, RoomListEvent.DismissBanner))
        }
    }

    @Test
    fun `present - the search is the global one when it is on, else the list's`() = runTest {
        val globalEvents = EventsRecorder<GlobalSearchEvent>()
        createSpiralHomePresenter(
            roomListState = aRoomListState(globalSearchState = aGlobalSearchState(isEnabled = true, eventSink = globalEvents)),
        ).test {
            awaitLastSequentialItem().eventSink(SpiralHomeEvent.ToggleSearch)
            globalEvents.assertSingle(GlobalSearchEvent.ToggleSearchVisibility)
        }
        val events = EventsRecorder<RoomListEvent>()
        createSpiralHomePresenter(
            roomListState = aRoomListState(globalSearchState = aGlobalSearchState(isEnabled = false), eventSink = events),
        ).test {
            awaitLastSequentialItem().eventSink(SpiralHomeEvent.ToggleSearch)
            events.assertSingle(RoomListEvent.ToggleSearchResults)
        }
    }

    @Test
    fun `present - a route from outside closes the sheets and the dialogs, and sets the search`() = runTest {
        val listEvents = EventsRecorder<RoomListEvent>()
        val globalEvents = EventsRecorder<GlobalSearchEvent>()
        val searchEvents = EventsRecorder<RoomListSearchEvent>()
        val leaveEvents = EventsRecorder<LeaveRoomEvent>()
        val inviteEvents = EventsRecorder<AcceptDeclineInviteEvent>()
        createSpiralHomePresenter(
            roomListState = aRoomListState(
                globalSearchState = aGlobalSearchState(eventSink = globalEvents),
                searchState = aRoomListSearchState(eventSink = searchEvents),
                leaveRoomState = aLeaveRoomState(eventSink = leaveEvents),
                acceptDeclineInviteState = anAcceptDeclineInviteState(eventSink = inviteEvents),
                eventSink = listEvents,
            ),
        ).test {
            val state = awaitLastSequentialItem()
            state.eventSink(SpiralHomeEvent.ShowRoot(isSearchOpen = false))
            listEvents.assertList(listOf(RoomListEvent.HideContextMenu, RoomListEvent.HideDeclineInviteMenu))
            globalEvents.assertSingle(GlobalSearchEvent.SetSearchVisibility(isVisible = false))
            searchEvents.assertSingle(RoomListSearchEvent.SetSearchVisibility(isVisible = false))
            leaveEvents.assertSingle(LeaveRoomEvent.DismissDialog)
            inviteEvents.assertSingle(AcceptDeclineInviteEvent.DismissDialog)
            assertThat(state.chatsState.isRecoveryBannerDismissed).isFalse()
        }
    }

    @Test
    fun `present - people are searched only on the Chats segment of an open search`() = runTest {
        val directory = FakePeopleDirectory { _, _ -> listOf(MatrixUser(UserId("@olena:spiral.md"), "Olena")) }
        val search = aGlobalSearchState(isSearchActive = true, queryState = TextFieldState("olena"), currentTarget = GlobalSearchTarget.MESSAGES)
        val roomListStates = MutableStateFlow(aRoomListState(globalSearchState = search))
        val presenter = createSpiralHomePresenter(roomListStates = roomListStates, chatsPeopleSearch = aChatsPeopleSearch(directory = directory))
        val state = backgroundScope.launchMolecule(RecompositionMode.Immediate) { presenter.present() }
        fun settle() {
            runCurrent()
            advanceTimeBy(1.seconds)
            runCurrent()
        }
        // Messages, then the search closed and opened again on Messages, and closed on Chats
        settle()
        roomListStates.value = aRoomListState(globalSearchState = search.copy(isSearchActive = false))
        settle()
        roomListStates.value = aRoomListState(globalSearchState = search)
        settle()
        roomListStates.value = aRoomListState(globalSearchState = search.copy(isSearchActive = false, currentTarget = GlobalSearchTarget.ROOMS))
        settle()
        assertThat(state.value.people.section).isEqualTo(PeopleSection.Hidden)
        assertThat(directory.queries).isEmpty()
        // Chats, open
        roomListStates.value = aRoomListState(globalSearchState = search.copy(currentTarget = GlobalSearchTarget.ROOMS))
        settle()
        assertThat(state.value.people.section).isInstanceOf(PeopleSection.People::class.java)
        assertThat(directory.queries).containsExactly("olena")
    }

    private fun SpiralHomeState.badges() = tabs.associate { it.tab to it.badgeCount }
}

private object NeverKnownTab : HomeTabContribution by FakeHomeTabContribution(HomeTab.Feed) {
    override val badgeCount: Flow<Int> = emptyFlow()
}

internal fun createSpiralHomePresenter(
    client: MatrixClient = FakeMatrixClient(),
    snackbarDispatcher: SnackbarDispatcher = SnackbarDispatcher(),
    roomListState: RoomListState = aRoomListState(),
    roomListStates: MutableStateFlow<RoomListState> = MutableStateFlow(roomListState),
    tabSelector: HomeTabSelector = FakeHomeTabSelector(),
    contributions: Set<HomeTabContribution> = emptySet(),
    chatsBadge: ChatsBadge = aChatsBadge(),
    chatsPeopleSearch: ChatsPeopleSearch = aChatsPeopleSearch(),
) = SpiralHomePresenter(
    client = client,
    snackbarDispatcher = snackbarDispatcher,
    chatsPresenter = createChatsPresenter(
        roomListPresenter = Presenter {
            val state by roomListStates.collectAsState()
            state
        },
    ),
    tabSelector = tabSelector,
    contributions = contributions,
    chatsBadge = chatsBadge,
    chatsPeopleSearch = chatsPeopleSearch,
)

internal fun aChatsBadge(
    rooms: MutableStateFlow<List<RoomSummary>> = MutableStateFlow(emptyList()),
) = ChatsBadge(
    roomListService = FakeRoomListService(allRooms = FakeDynamicRoomList(summaries = rooms)),
    seenInvitesStore = InMemorySeenInvitesStore(),
)
