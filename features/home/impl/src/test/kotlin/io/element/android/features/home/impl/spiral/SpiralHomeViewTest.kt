/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.roomlist.aContextMenuShown
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.roomlist.aRoomsContentState
import io.element.android.features.home.impl.roomlist.aSkeletonContentState
import io.element.android.features.home.impl.roomlist.generateRoomListRoomSummaryList
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.home.impl.search.aGlobalSearchState
import io.element.android.features.home.impl.spiral.people.ChatsPeopleEvent
import io.element.android.features.home.impl.spiral.people.ChatsPeopleState
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabPage
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.hometabs.test.FakeHomeTabContribution
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.pressBackKey
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test

class SpiralHomeViewTest : RobolectricTest() {
    @Test
    fun `Chats has its title and its search, and no account icon`() = runAndroidComposeUiTest<ComponentActivity> {
        setHomeView(aSpiralHomeState(roomListState = aRoomListState(contentState = aSkeletonContentState())))
        onNodeWithText(activity!!.getString(R.string.screen_home_tab_chats)).assertIsDisplayed()
        onNodeWithContentDescription(activity!!.getString(CommonStrings.action_search)).assertIsDisplayed()
        // Element's account icon, which opens the settings
        onNodeWithTag(TestTags.homeScreenSettings.value).assertDoesNotExist()
    }

    @Test
    fun `a tap on a tab and on the search are told`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralHomeEvent>()
        setHomeView(aSpiralHomeState(eventSink = events))
        onNodeWithTag(HomeTab.Agents.testTag).performClick()
        onNodeWithTag(HomeTab.Chats.testTag).performClick()
        onNodeWithContentDescription(activity!!.getString(CommonStrings.action_search)).performClick()
        events.assertList(
            listOf(SpiralHomeEvent.TabClick(HomeTab.Agents), SpiralHomeEvent.TabClick(HomeTab.Chats), SpiralHomeEvent.ToggleSearch)
        )
    }

    @Test
    fun `back on another tab is Chats`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralHomeEvent>()
        setHomeView(aSpiralHomeState(selectedTab = HomeTab.Settings, eventSink = events))
        pressBackKey()
        events.assertSingle(SpiralHomeEvent.BackToChats)
    }

    @Test
    fun `back on Chats is the system's`() = runAndroidComposeUiTest<ComponentActivity> {
        setHomeView(aSpiralHomeState(selectedTab = HomeTab.Chats))
        assertThat(activity!!.onBackPressedDispatcher.hasEnabledCallbacks()).isFalse()
    }

    @Test
    fun `the button opens its route, once for a double tap`() = runAndroidComposeUiTest<ComponentActivity> {
        val onRoute = lambdaRecorder<HomeRoute, Unit> {}
        setHomeView(aSpiralHomeState(), onRoute = onRoute)
        mainClock.autoAdvance = false
        onNodeWithTag(TestTags.floatingActionButton.value).performClick()
        onNodeWithTag(TestTags.floatingActionButton.value).performClick()
        onRoute.assertions().isCalledOnce().with(value(HomeRoute.StartChat))
        mainClock.advanceTimeBy(400)
        onNodeWithTag(TestTags.floatingActionButton.value).performClick()
        onRoute.assertions().isCalledExactly(2)
    }

    @Test
    fun `a room opens once for a double tap`() = runAndroidComposeUiTest<ComponentActivity> {
        val onRoomClick = lambdaRecorder<RoomId, EventId?, Unit> { _, _ -> }
        val rooms = generateRoomListRoomSummaryList()
        setHomeView(
            aSpiralHomeState(roomListState = aRoomListState(contentState = aRoomsContentState(summaries = rooms))),
            onRoomClick = onRoomClick,
        )
        mainClock.autoAdvance = false
        val row = onNodeWithContentDescription(rooms.first().name!! + ",", substring = true)
        row.performClick()
        row.performClick()
        onRoomClick.assertions().isCalledOnce().with(value(rooms.first().roomId), value(null))
    }

    @Test
    fun `a tab draws its own root, and opens its routes`() = runAndroidComposeUiTest<ComponentActivity> {
        val onRoute = lambdaRecorder<HomeRoute, Unit> {}
        val route = HomeRoute.Settings(SettingsTarget.About)
        setHomeView(
            state = aSpiralHomeState(selectedTab = HomeTab.Settings),
            contributions = listOf(
                FakeHomeTabContribution(HomeTab.Settings) { scope, modifier ->
                    HomeTabPage(title = "My settings", scope = scope, modifier = modifier) {
                        Button(text = "About", onClick = { scope.open(route) })
                    }
                }
            ),
            onRoute = onRoute,
        )
        onNodeWithText("My settings").assertIsDisplayed()
        onNodeWithText("About").performClick()
        onRoute.assertions().isCalledOnce().with(value(route))
    }

    @Test
    fun `a second tap on Chats scrolls the list to the top`() = runAndroidComposeUiTest<ComponentActivity> {
        val reselections = MutableSharedFlow<HomeTab>(extraBufferCapacity = 1)
        val rooms = generateRoomListRoomSummaryList(numberOfRooms = 60)
        setHomeView(
            aSpiralHomeState(roomListState = aRoomListState(contentState = aRoomsContentState(summaries = rooms))),
            reselections = reselections,
        )
        onNodeWithContentDescription(rooms.first().name!! + ",", substring = true).assertIsDisplayed()
        onNode(hasScrollToIndexAction()).performScrollToIndex(50)
        onNodeWithContentDescription(rooms.first().name!! + ",", substring = true).assertDoesNotExist()
        // Not its tab
        reselections.tryEmit(HomeTab.Settings)
        waitForIdle()
        onNodeWithContentDescription(rooms.first().name!! + ",", substring = true).assertDoesNotExist()
        reselections.tryEmit(HomeTab.Chats)
        waitForIdle()
        onNodeWithContentDescription(rooms.first().name!! + ",", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a scroll to the top that a finger stops does not end the next ones`() = runAndroidComposeUiTest<ComponentActivity> {
        val reselections = MutableSharedFlow<HomeTab>(extraBufferCapacity = 1)
        val rooms = generateRoomListRoomSummaryList(numberOfRooms = 60)
        setHomeView(
            aSpiralHomeState(roomListState = aRoomListState(contentState = aRoomsContentState(summaries = rooms))),
            reselections = reselections,
        )
        val list = onNode(hasScrollToIndexAction())
        list.performScrollToIndex(50)
        mainClock.autoAdvance = false
        reselections.tryEmit(HomeTab.Chats)
        waitForIdle()
        repeat(4) { mainClock.advanceTimeByFrame() }
        // The finger takes the list, and the scroll is cancelled
        list.performTouchInput {
            down(center)
            moveBy(Offset(0f, -200f))
            up()
        }
        mainClock.advanceTimeBy(1_000)
        onNodeWithContentDescription(rooms.first().name!! + ",", substring = true).assertIsNotDisplayed()
        mainClock.autoAdvance = true
        waitForIdle()
        reselections.tryEmit(HomeTab.Chats)
        waitForIdle()
        onNodeWithContentDescription(rooms.first().name!! + ",", substring = true).assertIsDisplayed()
    }

    @Test
    fun `each tab keeps its scroll`() = runAndroidComposeUiTest<ComponentActivity> {
        var selectedTab by mutableStateOf(HomeTab.Settings)
        val contributions = listOf(HomeTab.Settings, HomeTab.Agents).map { tab ->
            FakeHomeTabContribution(tab) { _, modifier ->
                LazyColumn(modifier = modifier, state = rememberLazyListState()) {
                    items(List(100) { "${tab.name} $it" }) { Text(it) }
                }
            }
        }
        setSafeContent {
            HomeViewUnderTest(aSpiralHomeState(selectedTab = selectedTab), contributions.toImmutableList())
        }
        onNode(hasScrollToIndexAction()).performScrollToIndex(90)
        onNodeWithText("Settings 90").assertIsDisplayed()
        selectedTab = HomeTab.Agents
        waitForIdle()
        onNodeWithText("Agents 0").assertIsDisplayed()
        selectedTab = HomeTab.Settings
        waitForIdle()
        onNodeWithText("Settings 90").assertIsDisplayed()
    }

    @Test
    fun `the open search covers Home for a screen reader too`() = runAndroidComposeUiTest<ComponentActivity> {
        setHomeView(
            aSpiralHomeState(roomListState = aRoomListState(globalSearchState = aGlobalSearchState(isSearchActive = true)))
        )
        onNodeWithTag(HomeTab.Chats.testTag).assertDoesNotExist()
    }

    @Test
    fun `a person's chat found in the search opens as a chat result does, once`() = runAndroidComposeUiTest<ComponentActivity> {
        val peopleEvents = EventsRecorder<ChatsPeopleEvent>()
        val searchEvents = EventsRecorder<GlobalSearchEvent>()
        val opened = mutableListOf<Pair<RoomId, EventId?>>()
        setHomeView(
            aSpiralHomeState(
                roomListState = aRoomListState(globalSearchState = aGlobalSearchState(isSearchActive = true, eventSink = searchEvents)),
                people = ChatsPeopleState.None.copy(openChat = AsyncAction.Success(RoomId("!koval")), eventSink = peopleEvents),
            ),
            onRoomClick = { roomId, eventId -> opened += roomId to eventId },
        )
        waitForIdle()
        assertThat(opened).containsExactly(RoomId("!koval") to null)
        peopleEvents.assertSingle(ChatsPeopleEvent.ResetOpenChat)
        searchEvents.assertTrue(0) { it == GlobalSearchEvent.SaveRoomToHistory(RoomId("!koval")) }
    }

    @Test
    fun `back closes the open search before it changes the tab`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralHomeEvent>(expectEvents = false)
        var isClosed = false
        setHomeView(
            aSpiralHomeState(
                selectedTab = HomeTab.Settings,
                roomListState = aRoomListState(
                    globalSearchState = aGlobalSearchState(isSearchActive = true, eventSink = { isClosed = true }),
                ),
                eventSink = events,
            )
        )
        pressBackKey()
        assertThat(isClosed).isTrue()
    }

    @Test
    fun `the sheet of a room leads to its settings and its report`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<RoomListEvent>()
        val room = aRoomListRoomSummary()
        val menu = aContextMenuShown().copy(roomId = room.roomId)
        val onRoomSettingsClick = lambdaRecorder<RoomId, Unit> {}
        val onReportRoomClick = lambdaRecorder<RoomId, Unit> {}
        setHomeView(
            aSpiralHomeState(
                roomListState = aRoomListState(
                    contextMenu = menu,
                    contentState = aRoomsContentState(summaries = persistentListOf(room)),
                    eventSink = events,
                ),
            ),
            onRoomSettingsClick = onRoomSettingsClick,
            onReportRoomClick = onReportRoomClick,
        )
        clickOn(CommonStrings.common_settings)
        onRoomSettingsClick.assertions().isCalledOnce().with(value(menu.roomId))
        clickOn(CommonStrings.action_report_room)
        onReportRoomClick.assertions().isCalledOnce().with(value(menu.roomId))
        clickOn(CommonStrings.action_leave_room)
        events.assertTrue(3) { it == RoomListEvent.LeaveRoom(menu.roomId, needsConfirmation = true) }
    }

    @Test
    fun `the sheet of an assistant's chat has no Leave, and marks what the row says`() = runAndroidComposeUiTest<ComponentActivity> {
        val room = aRoomListRoomSummary(
            isDm = true,
            heroes = listOf(AvatarData(id = "@assistant-olena:server", name = "Olena", size = AvatarSize.RoomListItem)),
            // Quiet, and without "show all activity" the row shows nothing of it
            numberOfUnreadMessages = 3,
        )
        val events = EventsRecorder<RoomListEvent>(expectEvents = false)
        setHomeView(
            aSpiralHomeState(
                roomListState = aRoomListState(
                    contextMenu = aContextMenuShown().copy(roomId = room.roomId, hasNewContent = true),
                    contentState = aRoomsContentState(summaries = persistentListOf(room)),
                    eventSink = events,
                ),
            ),
        )
        onNodeWithText(activity!!.getString(CommonStrings.action_leave_room)).assertDoesNotExist()
        onNodeWithText(activity!!.getString(CommonStrings.action_report_room)).assertExists()
        onNodeWithText(activity!!.getString(R.string.screen_roomlist_mark_as_unread)).assertExists()
        onNodeWithText(activity!!.getString(CommonStrings.action_mark_as_read)).assertDoesNotExist()
    }

    @Test
    fun `the sheet of a room that isn't known has no Leave`() = runAndroidComposeUiTest<ComponentActivity> {
        setHomeView(
            aSpiralHomeState(roomListState = aRoomListState(contextMenu = aContextMenuShown(), contentState = aSkeletonContentState())),
        )
        onNodeWithText(activity!!.getString(CommonStrings.action_report_room)).assertExists()
        onNodeWithText(activity!!.getString(CommonStrings.action_leave_room)).assertDoesNotExist()
    }

    @Test
    fun `the sheet of an invite declines it, or declines and blocks`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<RoomListEvent>()
        val room = aRoomListRoomSummary(displayType = RoomSummaryDisplayType.INVITE)
        val onDeclineInviteAndBlockUser = lambdaRecorder<RoomListRoomSummary, Unit> {}
        setHomeView(
            aSpiralHomeState(
                roomListState = aRoomListState(
                    declineInviteMenu = RoomListState.DeclineInviteMenu.Shown(room),
                    contentState = aSkeletonContentState(),
                    eventSink = events,
                ),
            ),
            onDeclineInviteAndBlockUser = onDeclineInviteAndBlockUser,
        )
        clickOn(CommonStrings.action_decline)
        events.assertList(listOf(RoomListEvent.HideDeclineInviteMenu, RoomListEvent.DeclineInvite(room, blockUser = false)))
        clickOn(CommonStrings.action_decline_and_block)
        onDeclineInviteAndBlockUser.assertions().isCalledOnce().with(value(room))
    }

    @Test
    fun `the overlays of the list are there`() = runAndroidComposeUiTest<ComponentActivity> {
        setHomeView(aSpiralHomeState())
        onNodeWithText("accept decline").assertExists()
        onNodeWithText("leave room").assertExists()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setHomeView(
        state: SpiralHomeState,
        contributions: List<HomeTabContribution> = emptyList(),
        reselections: Flow<HomeTab> = emptyFlow(),
        onRoomClick: (RoomId, EventId?) -> Unit = { _, _ -> lambdaError() },
        onRoute: (HomeRoute) -> Unit = { lambdaError() },
        onRoomSettingsClick: (RoomId) -> Unit = { lambdaError() },
        onReportRoomClick: (RoomId) -> Unit = { lambdaError() },
        onDeclineInviteAndBlockUser: (RoomListRoomSummary) -> Unit = { lambdaError() },
    ) {
        setSafeContent {
            HomeViewUnderTest(
                state = state,
                contributions = contributions.toImmutableList(),
                reselections = reselections,
                onRoomClick = onRoomClick,
                onRoute = onRoute,
                onRoomSettingsClick = onRoomSettingsClick,
                onReportRoomClick = onReportRoomClick,
                onDeclineInviteAndBlockUser = onDeclineInviteAndBlockUser,
            )
        }
    }
}

@Composable
private fun HomeViewUnderTest(
    state: SpiralHomeState,
    contributions: ImmutableList<HomeTabContribution>,
    reselections: Flow<HomeTab> = emptyFlow(),
    onRoomClick: (RoomId, EventId?) -> Unit = { _, _ -> lambdaError() },
    onRoute: (HomeRoute) -> Unit = { lambdaError() },
    onRoomSettingsClick: (RoomId) -> Unit = { lambdaError() },
    onReportRoomClick: (RoomId) -> Unit = { lambdaError() },
    onDeclineInviteAndBlockUser: (RoomListRoomSummary) -> Unit = { lambdaError() },
) {
    SpiralHomeView(
        state = state,
        contributions = contributions,
        reselections = reselections,
        onRoomClick = onRoomClick,
        onRoute = onRoute,
        onSetUpRecoveryClick = { lambdaError() },
        onConfirmRecoveryKeyClick = { lambdaError() },
        onRoomSettingsClick = onRoomSettingsClick,
        onReportRoomClick = onReportRoomClick,
        onDeclineInviteAndBlockUser = onDeclineInviteAndBlockUser,
        acceptDeclineInviteView = { Text("accept decline") },
        leaveRoomView = { Text("leave room") },
    )
}
