/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import android.os.Looper
import androidx.compose.foundation.text.input.TextFieldState
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.node
import com.bumble.appyx.core.state.SavedStateMap
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.api.HomeEntryPoint
import io.element.android.features.home.impl.HomeFlowNode
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.home.impl.search.GlobalSearchState
import io.element.android.features.home.impl.search.aGlobalSearchState
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.test.FakeHomeTabContribution
import io.element.android.features.invite.test.declineandblock.FakeDeclineInviteAndBlockEntryPoint
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * What the node does with the selector and the saved state. No test of it waits for a frame: the node's frames come from Choreographer,
 * which Robolectric gives to the first test of a process only.
 */
class HomeFlowNodeWiringTest : RobolectricTest() {
    private val listEvents = mutableListOf<RoomListEvent>()
    private val searchEvents = mutableListOf<GlobalSearchEvent>()
    private val builtTabs = mutableListOf<HomeTab>()

    @Test
    fun `the tab and the open search come back`() = runTest {
        val selector = createSelector()
        val node = createNode(selector, globalSearchState = aSearch(isSearchActive = true, query = "olena"))
        selector.select(HomeTab.Settings)
        val saved = node.saveInstanceState { true }
        searchEvents.clear()

        val restoredSelector = createSelector()
        val search = aSearch()
        createNode(restoredSelector, savedStateMap = saved, globalSearchState = search)
        assertThat(restoredSelector.selected.value).isEqualTo(HomeTab.Settings)
        assertThat(searchEvents).containsExactly(GlobalSearchEvent.SetSearchVisibility(isVisible = true))
        assertThat(search.queryState.text.toString()).isEqualTo("olena")
        assertThat(listEvents).isEmpty()
    }

    @Test
    fun `without a saved state nothing is restored`() = runTest {
        val selector = createSelector()
        selector.select(HomeTab.Settings)
        createNode(selector)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        assertThat(searchEvents).isEmpty()
        assertThat(listEvents).isEmpty()
    }

    @Test
    fun `the tabs are told that Home is there`() = runTest {
        createNode(createSelector())
        assertThat(builtTabs).containsExactly(HomeTab.Settings)
    }

    @Test
    fun `a route pops what Home has over its tabs, closes the sheets and the search`() = runTest {
        val selector = createSelector()
        val node = createNode(selector)
        node.backstack.push(HomeFlowNode.NavTarget.ReportRoom(A_ROOM_ID))
        idle()
        assertThat(listEvents).isEmpty()
        selector.showRoot(HomeTab.Settings)
        idle()
        assertThat(node.backstack.activeElement).isEqualTo(HomeFlowNode.NavTarget.Root)
        assertThat(listEvents).containsExactly(RoomListEvent.HideContextMenu, RoomListEvent.HideDeclineInviteMenu)
        assertThat(searchEvents).containsExactly(GlobalSearchEvent.SetSearchVisibility(isVisible = false))
    }

    @Test
    fun `a route that was there before Home is answered, after what comes back`() = runTest {
        val saved = createNode(createSelector(), globalSearchState = aSearch(isSearchActive = true, query = "olena"))
            .saveInstanceState { true }
        searchEvents.clear()
        val selector = createSelector()
        selector.showRoot(HomeTab.Chats)
        createNode(selector, savedStateMap = saved)
        assertThat(searchEvents).containsExactly(
            GlobalSearchEvent.SetSearchVisibility(isVisible = true),
            GlobalSearchEvent.SetSearchVisibility(isVisible = false),
        ).inOrder()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun aSearch(
        isSearchActive: Boolean = false,
        query: String = "",
    ) = aGlobalSearchState(
        isSearchActive = isSearchActive,
        queryState = TextFieldState(query),
        eventSink = { searchEvents += it },
    )

    private fun createSelector() = DefaultHomeTabSelector(lazyOf(setOf(FakeHomeTabContribution(HomeTab.Settings))))

    private fun TestScope.createNode(
        selector: DefaultHomeTabSelector,
        savedStateMap: SavedStateMap? = null,
        globalSearchState: GlobalSearchState = aSearch(),
    ): HomeFlowNode {
        val contribution = object : HomeTabContribution by FakeHomeTabContribution(HomeTab.Settings) {
            override fun onHomeBuilt(homeScope: CoroutineScope) {
                builtTabs += tab
            }
        }
        val roomListState = aRoomListState(globalSearchState = globalSearchState, eventSink = { listEvents += it })
        return HomeFlowNode(
            buildContext = BuildContext.root(savedStateMap),
            plugins = listOf(FakeHomeCallback),
            matrixClient = FakeMatrixClient(),
            presenter = createSpiralHomePresenter(roomListState = roomListState, tabSelector = selector, contributions = setOf(contribution)),
            homeTabSelector = selector,
            homeTabContributions = setOf(contribution),
            analyticsService = FakeAnalyticsService(),
            acceptDeclineInviteView = { _, _, _, _ -> lambdaError() },
            reportRoomEntryPoint = { _, buildContext, _ -> node(buildContext) {} },
            declineInviteAndBlockUserEntryPoint = FakeDeclineInviteAndBlockEntryPoint(),
            changeRoomMemberRolesEntryPoint = { _, _, _, _ -> lambdaError() },
            leaveRoomRenderer = { _, _, _ -> lambdaError() },
            sessionCoroutineScope = backgroundScope,
        ).also {
            it.parentNodeTestHelper()
            idle()
        }
    }
}

private object FakeHomeCallback : HomeEntryPoint.Callback {
    override fun navigateToRoom(roomId: RoomId, eventId: EventId?, joinedRoom: JoinedRoom?) = lambdaError()
    override fun navigateToCreateRoom() = lambdaError()
    override fun navigateToCreateSpace() = lambdaError()
    override fun navigateToSettings() = lambdaError()
    override fun navigateToSetUpRecovery() = lambdaError()
    override fun navigateToEnterRecoveryKey() = lambdaError()
    override fun navigateToRoomSettings(roomId: RoomId) = lambdaError()
    override fun navigateToBugReport() = lambdaError()
    override fun navigateToAddAccount() = lambdaError()
    override fun navigateToSession(sessionId: SessionId) = lambdaError()
    override fun openRoute(route: HomeRoute) = lambdaError()
}
