/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.FabPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.roomlist.RoomListContextMenu
import io.element.android.features.home.impl.roomlist.RoomListDeclineInviteMenu
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.home.impl.search.GlobalSearchView
import io.element.android.features.home.impl.search.RoomListSearchView
import io.element.android.features.home.impl.spiral.chats.ChatRowUnread
import io.element.android.features.home.impl.spiral.chats.ChatsNavigation
import io.element.android.features.home.impl.spiral.chats.ChatsTab
import io.element.android.features.home.impl.spiral.people.ChatsPeopleOpenChatView
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabPage
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.androidutils.throttler.FirstThrottler
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.utils.lazyColumnContentPadding
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/** The space that the floating bar takes at the bottom of a list. */
private val barSpace = 96.dp

/** Home: the selected tab's root, and the floating bar over it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpiralHomeView(
    state: SpiralHomeState,
    contributions: ImmutableList<HomeTabContribution>,
    reselections: Flow<HomeTab>,
    onRoomClick: (RoomId, EventId?) -> Unit,
    onRoute: (HomeRoute) -> Unit,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onRoomSettingsClick: (RoomId) -> Unit,
    onReportRoomClick: (RoomId) -> Unit,
    onDeclineInviteAndBlockUser: (RoomListRoomSummary) -> Unit,
    acceptDeclineInviteView: @Composable () -> Unit,
    leaveRoomView: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    val firstThrottler = remember { FirstThrottler(300, coroutineScope) }
    val latestOnRoute by rememberUpdatedState(onRoute)
    val openRoute: (HomeRoute) -> Unit = remember {
        { route -> if (firstThrottler.canHandle()) latestOnRoute(route) }
    }
    val chatsNavigation = rememberChatsNavigation(
        canHandleClick = firstThrottler::canHandle,
        onRoomClick = onRoomClick,
        onRoomSettingsClick = onRoomSettingsClick,
        onReportRoomClick = onReportRoomClick,
        onSetUpRecoveryClick = onSetUpRecoveryClick,
        onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
        onRoute = openRoute,
    )
    val roomListState = state.roomListState
    Box(modifier) {
        val contextMenu = roomListState.contextMenu
        if (contextMenu is RoomListState.ContextMenu.Shown) {
            val row = state.chatsState.menuRow
            RoomListContextMenu(
                // What the row says is what can be marked
                contextMenu = if (row == null) contextMenu else contextMenu.copy(hasNewContent = row.unread != ChatRowUnread.None),
                canReportRoom = roomListState.canReportRoom,
                // Nothing is offered of a room that isn't known
                canLeaveRoom = row?.offersLeave ?: false,
                eventSink = roomListState.eventSink,
                onRoomSettingsClick = onRoomSettingsClick,
                onReportRoomClick = onReportRoomClick,
            )
        }
        if (roomListState.declineInviteMenu is RoomListState.DeclineInviteMenu.Shown) {
            RoomListDeclineInviteMenu(
                menu = roomListState.declineInviteMenu,
                canReportRoom = roomListState.canReportRoom,
                eventSink = roomListState.eventSink,
                onDeclineAndBlockClick = onDeclineInviteAndBlockUser,
                warnsOfAssistant = state.chatsState.declineMenuWarns,
            )
        }
        leaveRoomView()

        // Back goes to Chats first. The search, which is composed later, has its own handler and wins.
        BackHandler(enabled = state.selectedTab != HomeTab.Chats) {
            state.eventSink(SpiralHomeEvent.BackToChats)
        }
        val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)
        Scaffold(
            // The search covers Home, and a screen reader must not walk behind it
            modifier = if (state.isSearchActive) Modifier.clearAndSetSemantics {} else Modifier,
            contentWindowInsets = WindowInsets(0),
            floatingActionButtonPosition = FabPosition.Center,
            floatingActionButton = {
                if (!WindowInsets.isImeVisible) {
                    SpiralTabBar(
                        tabs = state.tabs,
                        selectedTab = state.selectedTab,
                        currentUser = state.currentUser,
                        onTabClick = { state.eventSink(SpiralHomeEvent.TabClick(it)) },
                        onFabClick = { openRoute(it.route) },
                        modifier = Modifier
                            .windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                            )
                            .zIndex(1f),
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { padding ->
            val scope = rememberHomeTabScope(
                tab = state.selectedTab,
                reselections = reselections,
                onRoute = openRoute,
            )
            val tabModifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
            rememberSaveableStateHolder().SaveableStateProvider(state.selectedTab.name) {
                if (state.selectedTab == HomeTab.Chats) {
                    ChatsTab(
                        state = state.chatsState,
                        scope = scope,
                        navigation = chatsNavigation,
                        onSearchClick = { state.eventSink(SpiralHomeEvent.ToggleSearch) },
                        modifier = tabModifier,
                    )
                } else {
                    contributions.find { it.tab == state.selectedTab }?.Render(scope, tabModifier)
                }
            }
        }

        val overlayModifier = Modifier
            .fillMaxSize()
            .background(ElementTheme.colors.bgCanvasDefault)
        if (roomListState.globalSearchState.isEnabled) {
            GlobalSearchView(
                state = roomListState.globalSearchState,
                onSelectSearchResult = { roomId, eventId -> if (firstThrottler.canHandle()) onRoomClick(roomId, eventId) },
                modifier = overlayModifier,
                people = state.people,
            )
            // A person's chat opens as a chat result does; a new one is confirmed first, as in Start chat
            ChatsPeopleOpenChatView(
                state = state.people,
                onOpenRoom = { roomId ->
                    onRoomClick(roomId, null)
                    roomListState.globalSearchState.eventSink(GlobalSearchEvent.SaveRoomToHistory(roomId))
                },
            )
        } else {
            RoomListSearchView(
                state = roomListState.searchState,
                eventSink = roomListState.eventSink,
                hideInvitesAvatars = roomListState.hideInvitesAvatars,
                onRoomClick = { roomId -> if (firstThrottler.canHandle()) onRoomClick(roomId, null) },
                modifier = overlayModifier,
            )
        }

        acceptDeclineInviteView()
    }
}

/** The same for as long as Home lives, so that a change elsewhere draws no row again. */
@Composable
private fun rememberChatsNavigation(
    canHandleClick: () -> Boolean,
    onRoomClick: (RoomId, EventId?) -> Unit,
    onRoomSettingsClick: (RoomId) -> Unit,
    onReportRoomClick: (RoomId) -> Unit,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onRoute: (HomeRoute) -> Unit,
): ChatsNavigation {
    val latestCanHandleClick by rememberUpdatedState(canHandleClick)
    val latestOnRoomClick by rememberUpdatedState(onRoomClick)
    val latestOnRoomSettingsClick by rememberUpdatedState(onRoomSettingsClick)
    val latestOnReportRoomClick by rememberUpdatedState(onReportRoomClick)
    val latestOnSetUpRecoveryClick by rememberUpdatedState(onSetUpRecoveryClick)
    val latestOnConfirmRecoveryKeyClick by rememberUpdatedState(onConfirmRecoveryKeyClick)
    val latestOnRoute by rememberUpdatedState(onRoute)
    return remember {
        ChatsNavigation(
            onRoomClick = { if (latestCanHandleClick()) latestOnRoomClick(it, null) },
            onRoomSettingsClick = { if (latestCanHandleClick()) latestOnRoomSettingsClick(it) },
            onReportRoomClick = { if (latestCanHandleClick()) latestOnReportRoomClick(it) },
            onStartChatClick = { latestOnRoute(HomeRoute.StartChat) },
            onSetUpRecoveryClick = { if (latestCanHandleClick()) latestOnSetUpRecoveryClick() },
            onConfirmRecoveryKeyClick = { if (latestCanHandleClick()) latestOnConfirmRecoveryKeyClick() },
            onLostRecoveryKeyClick = { latestOnRoute(HomeRoute.ResetEncryption) },
        )
    }
}

@Composable
private fun rememberHomeTabScope(
    tab: HomeTab,
    reselections: Flow<HomeTab>,
    onRoute: (HomeRoute) -> Unit,
): HomeTabScope {
    val padding by rememberUpdatedState(lazyColumnContentPadding + PaddingValues(bottom = barSpace))
    return remember(tab, reselections, onRoute) {
        ShellTabScope(
            reselections = reselections.filter { it == tab }.map { },
            padding = { padding },
            onRoute = onRoute,
        )
    }
}

@Stable
private class ShellTabScope(
    override val reselections: Flow<Unit>,
    private val padding: () -> PaddingValues,
    private val onRoute: (HomeRoute) -> Unit,
) : HomeTabScope {
    override val bottomBarPadding: PaddingValues
        get() = padding()

    override fun open(route: HomeRoute) = onRoute(route)
}

@PreviewsDayNight
@Composable
internal fun SpiralHomeViewPreview(@PreviewParameter(SpiralHomeStatePreviewParam::class) state: SpiralHomeState) = ElementPreview {
    ContentToPreview(state)
}

@Preview
@Composable
internal fun SpiralHomeViewA11yPreview() = ElementPreview {
    ContentToPreview(aSpiralHomeState())
}

@Preview(widthDp = 360, heightDp = 640, fontScale = 2f)
@Composable
internal fun SpiralHomeViewLargeFontPreview() = ElementPreview {
    ContentToPreview(aSpiralHomeState())
}

@Composable
private fun ContentToPreview(state: SpiralHomeState) {
    SpiralHomeView(
        state = state,
        contributions = persistentListOf(PreviewTab),
        reselections = emptyFlow(),
        onRoomClick = { _, _ -> },
        onRoute = {},
        onSetUpRecoveryClick = {},
        onConfirmRecoveryKeyClick = {},
        onRoomSettingsClick = {},
        onReportRoomClick = {},
        onDeclineInviteAndBlockUser = {},
        acceptDeclineInviteView = {},
        leaveRoomView = {},
    )
}

private object PreviewTab : HomeTabContribution {
    override val tab = HomeTab.Agents
    override val badgeCount = emptyFlow<Int>()
    override val fab = null

    @Composable
    override fun Render(scope: HomeTabScope, modifier: Modifier) {
        HomeTabPage(title = tab.name, scope = scope, modifier = modifier) {}
    }
}
