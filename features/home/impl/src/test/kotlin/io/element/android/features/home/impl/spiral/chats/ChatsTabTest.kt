/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.spiral.chats

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.model.anInviteSender
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.SecurityBannerState
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.roomlist.aRoomsContentState
import io.element.android.features.home.impl.roomlist.anEmptyContentState
import io.element.android.features.home.impl.roomlist.generateRoomListRoomSummaryList
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test

class ChatsTabTest : RobolectricTest() {
    @Test
    fun `nothing is drawn while the cache is read`() = runAndroidComposeUiTest<ComponentActivity> {
        setTab(aChatsState(content = ChatsContentState.WaitingForCache))
        onNodeWithText(activity!!.getString(R.string.screen_home_tab_chats)).assertIsDisplayed()
        onNodeWithContentDescription(activity!!.getString(CommonStrings.common_loading)).assertDoesNotExist()
        onNode(hasScrollToIndexAction()).assertDoesNotExist()
        onNodeWithText(activity!!.getString(R.string.screen_roomlist_empty_title)).assertDoesNotExist()
    }

    // «Connecting…» in place of «Chats» while sync isn't live (operator, 2026-12-12), the room header's words
    @Test
    fun `the title says connecting in place of Chats`() = runAndroidComposeUiTest<ComponentActivity> {
        setTab(aChatsState(isConnecting = true))
        onNodeWithText(activity!!.getString(SpiralStrings.screen_room_header_connecting)).assertIsDisplayed()
        onNodeWithText(activity!!.getString(R.string.screen_home_tab_chats)).assertDoesNotExist()
    }

    @Test
    fun `connecting is announced, also as the screen appears, Chats is not`() = runAndroidComposeUiTest<ComponentActivity> {
        var isConnecting by mutableStateOf(true)
        setSafeContent { ChatsTabUnderTest(aChatsState(isConnecting = isConnecting)) }
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        // Opened offline: said as it appears, as iOS does
        onAllNodes(live).assertCountEquals(1)
        isConnecting = false
        onNodeWithText(activity!!.getString(R.string.screen_home_tab_chats)).assertIsDisplayed()
        // «Chats» coming back isn't news, as on iOS
        onAllNodes(live).assertCountEquals(0)
        isConnecting = true
        onAllNodes(live).assertCountEquals(1)
        onNode(live).assertTextEquals(activity!!.getString(SpiralStrings.screen_room_header_connecting))
    }

    @Test
    fun `a screen opened with Chats announces nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        setTab(aChatsState(isConnecting = false))
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assertCountEquals(0)
    }

    @Test
    fun `the bar keeps its height while connecting`() = runAndroidComposeUiTest<ComponentActivity> {
        var isConnecting by mutableStateOf(false)
        setSafeContent { ChatsTabUnderTest(aChatsState(isConnecting = isConnecting)) }
        val search = onNodeWithContentDescription(activity!!.getString(CommonStrings.action_search))
        val before = search.getUnclippedBoundsInRoot()
        isConnecting = true
        onNodeWithText(activity!!.getString(SpiralStrings.screen_room_header_connecting)).assertIsDisplayed()
        assertThat(search.getUnclippedBoundsInRoot()).isEqualTo(before)
    }

    @Test
    fun `the placeholders are one element`() = runAndroidComposeUiTest<ComponentActivity> {
        setTab(aChatsState(content = ChatsContentState.Placeholders(10)))
        onNodeWithContentDescription(activity!!.getString(CommonStrings.common_loading)).assertIsDisplayed()
        onNode(hasScrollToIndexAction()).assertDoesNotExist()
    }

    @Test
    fun `the empty state starts a chat`() = runAndroidComposeUiTest<ComponentActivity> {
        val onStartChatClick = lambdaRecorder<Unit> {}
        setTab(aChatsState(aRoomListState(contentState = anEmptyContentState())), navigation = aNavigation(onStartChatClick = onStartChatClick))
        onNodeWithText(activity!!.getString(R.string.screen_roomlist_empty_title)).assertIsDisplayed()
        onNodeWithText(activity!!.getString(R.string.screen_roomlist_empty_message)).assertIsDisplayed()
        clickOn(CommonStrings.action_start_chat)
        onStartChatClick.assertions().isCalledOnce()
    }

    @Test
    fun `nothing left by the filters`() = runAndroidComposeUiTest<ComponentActivity> {
        setTab(
            aChatsState(
                content = ChatsContentState.NoMatches(
                    title = R.string.screen_roomlist_filter_people_empty_state_title,
                    message = R.string.screen_roomlist_filter_mixed_empty_state_subtitle,
                )
            )
        )
        onNodeWithText(activity!!.getString(R.string.screen_roomlist_filter_people_empty_state_title)).assertIsDisplayed()
    }

    @Test
    fun `the banner that asks for the key enters it, loses it or goes`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ChatsEvent>()
        val onConfirm = lambdaRecorder<Unit> {}
        val onLost = lambdaRecorder<Unit> {}
        setTab(
            state = aChatsState(
                roomListState = aRoomListState(contentState = aRoomsContentState(securityBannerState = SecurityBannerState.RecoveryKeyConfirmation)),
                eventSink = { if (it !is ChatsEvent.VisibleRowsChanged) events(it) },
            ),
            navigation = aNavigation(onConfirmRecoveryKeyClick = onConfirm, onLostRecoveryKeyClick = onLost),
        )
        onNodeWithText(activity!!.getString(SpiralStrings.confirm_recovery_key_banner_title_spiral)).assertIsDisplayed()
        clickOn(SpiralStrings.confirm_recovery_key_banner_primary_button_title_spiral)
        onConfirm.assertions().isCalledOnce()
        clickOn(SpiralStrings.confirm_recovery_key_banner_secondary_button_title_spiral)
        onLost.assertions().isCalledOnce()
        clickOnContentDescription(CommonStrings.action_close)
        events.assertSingle(ChatsEvent.DismissBanner(ChatsBanner.ConfirmRecoveryKey))
    }

    @Test
    fun `the banner that sets the recovery up has one button`() = runAndroidComposeUiTest<ComponentActivity> {
        val onSetUp = lambdaRecorder<Unit> {}
        setTab(
            state = aChatsState(aRoomListState(contentState = anEmptyContentState(securityBannerState = SecurityBannerState.SetUpRecovery))),
            navigation = aNavigation(onSetUpRecoveryClick = onSetUp),
        )
        clickOn(SpiralStrings.banner_set_up_recovery_submit_spiral)
        onSetUp.assertions().isCalledOnce()
    }

    @Test
    fun `the rows on the screen are told by their places among the rows`() = runAndroidComposeUiTest<ComponentActivity> {
        val ranges = mutableListOf<IntRange>()
        setTab(
            aChatsState(
                roomListState = aRoomListState(contentState = aRoomsContentState(summaries = generateRoomListRoomSummaryList(50))),
                eventSink = { if (it is ChatsEvent.VisibleRowsChanged) ranges += it.range },
            )
        )
        waitForIdle()
        assertThat(ranges.last().first).isEqualTo(0)
        // The item 20 is the row 19: the banner's slot is the item 0
        onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        waitForIdle()
        assertThat(ranges.last().first).isEqualTo(19)
        onNode(hasScrollToIndexAction()).performScrollToIndex(50)
        waitForIdle()
        assertThat(ranges.last().last).isEqualTo(49)
    }

    @Test
    fun `another room in a row's place is another row to a screen reader`() = runAndroidComposeUiTest<ComponentActivity> {
        val rooms = generateRoomListRoomSummaryList(3)
        var summaries by mutableStateOf(rooms)
        setSafeContent {
            ChatsTabUnderTest(aChatsState(aRoomListState(contentState = aRoomsContentState(summaries = summaries))))
        }
        fun rowId(index: Int) = onNode(hasContentDescription("Room#$index,", substring = true)).fetchSemanticsNode().id
        val first = rowId(0)
        summaries = listOf(rooms[1], rooms[0], rooms[2]).toImmutableList()
        waitForIdle()
        // What was chosen for the first row is nobody's now
        assertThat(listOf(rowId(0), rowId(1))).doesNotContain(first)
    }

    @Test
    fun `the list that leaves the screen says so`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<ChatsEvent>()
        var isShown by mutableStateOf(true)
        setSafeContent {
            if (isShown) {
                ChatsTabUnderTest(aChatsState(eventSink = { events += it }))
            }
        }
        waitForIdle()
        assertThat(events).doesNotContain(ChatsEvent.ListHidden)
        isShown = false
        waitForIdle()
        assertThat(events.last()).isEqualTo(ChatsEvent.ListHidden)
    }

    @Test
    fun `a row's action without its sheet`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<RoomListEvent>()
        val onSettings = lambdaRecorder<RoomId, Unit> {}
        val onReport = lambdaRecorder<RoomId, Unit> {}
        val room = aRoomListRoomSummary(name = "Room", numberOfUnreadNotifications = 1)
        setTab(
            state = aChatsState(aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(room)), eventSink = events)),
            navigation = aNavigation(onRoomSettingsClick = onSettings, onReportRoomClick = onReport),
        )
        val row = onNode(hasContentDescription("Room", substring = true)).fetchSemanticsNode()
        row.config[SemanticsActions.CustomActions].forEach { it.action() }
        events.assertList(
            listOf(
                RoomListEvent.MarkAsRead(room.roomId),
                RoomListEvent.SetRoomIsFavorite(room.roomId, isFavorite = true),
                RoomListEvent.LeaveRoom(room.roomId, needsConfirmation = true),
            )
        )
        onSettings.assertions().isCalledOnce().with(value(room.roomId))
        onReport.assertions().isCalledOnce().with(value(room.roomId))
    }

    @Test
    fun `an invite is accepted, or its decline asks`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<RoomListEvent>()
        val invite = aRoomListRoomSummary(name = "Invite", displayType = RoomSummaryDisplayType.INVITE, isDm = true, inviteSender = anInviteSender())
        val onRoomClick = lambdaRecorder<RoomId, Unit> {}
        setTab(
            state = aChatsState(aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(invite)), eventSink = events)),
            navigation = aNavigation(onRoomClick = onRoomClick),
        )
        clickOn(CommonStrings.action_accept)
        clickOn(CommonStrings.action_decline)
        events.assertList(listOf(RoomListEvent.AcceptInvite(invite), RoomListEvent.ShowDeclineInviteMenu(invite)))
        onAllNodesWithText("Invite")[0].assertIsDisplayed()
        // A screen reader has the id as it is
        onNodeWithContentDescription("@bob:domain").assertIsDisplayed()
    }

    @Test
    fun `an agent's invite says that it is one`() = runAndroidComposeUiTest<ComponentActivity> {
        val invite = aRoomListRoomSummary(
            name = "Olena",
            displayType = RoomSummaryDisplayType.INVITE,
            isDm = true,
            inviteSender = anInviteSender(userId = UserId("@assistant-olena:domain")),
        )
        setTab(aChatsState(aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(invite)))))
        onNodeWithContentDescription("Olena, Agent").assertIsDisplayed()
    }

    @Test
    fun `an id is drawn from its sign, and wraps only after its separators`() {
        assertThat("@bob.w:spiral.md".drawnId()).isEqualTo("\u2066@bob.\u200Bw:\u200Bspiral.\u200Bmd\u2069")
    }

    @Test
    fun `with a large font an invite's buttons are one under the other, with the largest one the avatar leaves`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val invite = aChatRowState(aRoomListRoomSummary(name = "Invite", displayType = RoomSummaryDisplayType.INVITE))
            var fontScale by mutableFloatStateOf(1f)
            setSafeContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    InviteRow(row = invite, hideAvatars = false, onClick = {}, onAcceptClick = {}, onDeclineClick = {})
                }
            }
            fun top(res: Int) = onNodeWithText(activity!!.getString(res)).getUnclippedBoundsInRoot().top
            fun nameStart() = onNodeWithContentDescription("Invite", useUnmergedTree = true).getUnclippedBoundsInRoot().left
            assertThat(top(CommonStrings.action_accept)).isEqualTo(top(CommonStrings.action_decline))
            assertThat(nameStart()).isEqualTo(84.dp)
            fontScale = 1.5f
            waitForIdle()
            assertThat(top(CommonStrings.action_accept)).isLessThan(top(CommonStrings.action_decline))
            assertThat(nameStart()).isEqualTo(84.dp)
            fontScale = 2f
            waitForIdle()
            assertThat(nameStart()).isEqualTo(16.dp)
        }

    private fun AndroidComposeUiTest<ComponentActivity>.clickOnContentDescription(res: Int) {
        onNodeWithContentDescription(activity!!.getString(res)).performClick()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setTab(
        state: ChatsState,
        navigation: ChatsNavigation = aNavigation(),
        onSearchClick: () -> Unit = { lambdaError() },
    ) = setSafeContent {
        ChatsTabUnderTest(state = state, navigation = navigation, onSearchClick = onSearchClick)
    }
}

internal fun aNavigation(
    onRoomClick: (RoomId) -> Unit = { lambdaError() },
    onRoomSettingsClick: (RoomId) -> Unit = { lambdaError() },
    onReportRoomClick: (RoomId) -> Unit = { lambdaError() },
    onStartChatClick: () -> Unit = { lambdaError() },
    onSetUpRecoveryClick: () -> Unit = { lambdaError() },
    onConfirmRecoveryKeyClick: () -> Unit = { lambdaError() },
    onLostRecoveryKeyClick: () -> Unit = { lambdaError() },
) = ChatsNavigation(
    onRoomClick = onRoomClick,
    onRoomSettingsClick = onRoomSettingsClick,
    onReportRoomClick = onReportRoomClick,
    onStartChatClick = onStartChatClick,
    onSetUpRecoveryClick = onSetUpRecoveryClick,
    onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
    onLostRecoveryKeyClick = onLostRecoveryKeyClick,
)

@Composable
internal fun ChatsTabUnderTest(
    state: ChatsState,
    navigation: ChatsNavigation = aNavigation(),
    onSearchClick: () -> Unit = { lambdaError() },
) {
    ChatsTab(
        state = state,
        scope = object : HomeTabScope {
            override val bottomBarPadding = PaddingValues()
            override val reselections: Flow<Unit> = emptyFlow()
            override fun open(route: HomeRoute) = lambdaError()
        },
        navigation = navigation,
        onSearchClick = onSearchClick,
    )
}
