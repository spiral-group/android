/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.zacsweers.metro.Inject
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.home.impl.search.GlobalSearchResults
import io.element.android.features.home.impl.search.GlobalSearchTarget
import io.element.android.features.home.impl.search.RoomListSearchEvent
import io.element.android.features.home.impl.spiral.chats.ChatsState
import io.element.android.features.home.impl.spiral.people.ChatsPeopleSearch
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.features.hometabs.api.HomeTabSelector
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteEvent
import io.element.android.features.leaveroom.api.LeaveRoomEvent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.icons.CompoundDrawables
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart

private val startChatFab = HomeTabFab(
    icon = CompoundDrawables.ic_compound_plus,
    label = CommonStrings.action_start_chat,
    route = HomeRoute.StartChat,
)

@Inject
class SpiralHomePresenter(
    private val client: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val chatsPresenter: Presenter<ChatsState>,
    private val tabSelector: HomeTabSelector,
    contributions: Set<HomeTabContribution>,
    private val chatsBadge: ChatsBadge,
    private val chatsPeopleSearch: ChatsPeopleSearch,
) : Presenter<SpiralHomeState> {
    private val contributions = contributions.filter { it.isAvailable }

    @Composable
    override fun present(): SpiralHomeState {
        val currentUser by client.userProfile.collectAsState()
        LaunchedEffect(Unit) {
            // Force a refresh of the profile
            client.getUserProfile()
        }
        val selectedTab by tabSelector.selected.collectAsState()
        val tabs by remember { tabsFlow() }.collectAsState(initial = remember { tabs(badges = emptyMap()) })
        val chatsState = chatsPresenter.present()
        val roomListState = chatsState.roomListState
        val search = roomListState.globalSearchState
        // «People in Spiral» (1.0.5), only while the Chats segment of an open search is shown
        val people = chatsPeopleSearch.present(
            query = search.queryState.text.toString(),
            isChats = search.isEnabled && search.isSearchActive && search.currentTarget == GlobalSearchTarget.ROOMS,
            hasChatResults = (search.results.dataOrNull() as? GlobalSearchResults.RoomListResults)?.results?.isNotEmpty() == true,
        )

        fun handleEvent(event: SpiralHomeEvent) {
            when (event) {
                is SpiralHomeEvent.TabClick -> tabSelector.onTabClick(event.tab)
                SpiralHomeEvent.BackToChats -> tabSelector.select(HomeTab.Chats)
                SpiralHomeEvent.ToggleSearch -> if (roomListState.globalSearchState.isEnabled) {
                    roomListState.globalSearchState.eventSink(GlobalSearchEvent.ToggleSearchVisibility)
                } else {
                    roomListState.eventSink(RoomListEvent.ToggleSearchResults)
                }
                is SpiralHomeEvent.ShowRoot -> {
                    roomListState.eventSink(RoomListEvent.HideContextMenu)
                    roomListState.eventSink(RoomListEvent.HideDeclineInviteMenu)
                    roomListState.leaveRoomState.eventSink(LeaveRoomEvent.DismissDialog)
                    roomListState.acceptDeclineInviteState.eventSink(AcceptDeclineInviteEvent.DismissDialog)
                    // Set and not toggled: what this composition knows about the search can be behind by a request. The list's own
                    // search is on the screen only when the global one is off.
                    roomListState.globalSearchState.eventSink(GlobalSearchEvent.SetSearchVisibility(event.isSearchOpen))
                    roomListState.searchState.eventSink(RoomListSearchEvent.SetSearchVisibility(event.isSearchOpen))
                }
            }
        }

        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()
        return SpiralHomeState(
            selectedTab = selectedTab,
            tabs = tabs,
            currentUser = currentUser,
            chatsState = chatsState,
            snackbarMessage = snackbarMessage,
            people = people,
            eventSink = ::handleEvent,
        )
    }

    private fun tabsFlow(): Flow<ImmutableList<HomeTabItem>> {
        val badges = contributions.map { contribution -> contribution.tab to contribution.badgeCount } + (HomeTab.Chats to chatsBadge.count)
        // A badge that is not known yet does not hold the others
        return combine(badges.map { (_, count) -> count.onStart { emit(0) } }) { counts ->
            tabs(badges = badges.mapIndexed { index, (tab, _) -> tab to counts[index] }.toMap())
        }
    }

    private fun tabs(badges: Map<HomeTab, Int>): ImmutableList<HomeTabItem> {
        val fabs = contributions.associate { it.tab to it.fab } + (HomeTab.Chats to startChatFab)
        return fabs.keys.sorted()
            .map { tab -> HomeTabItem(tab = tab, badgeCount = badges[tab] ?: 0, fab = fabs[tab]) }
            .toImmutableList()
    }
}
