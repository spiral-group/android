/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.home.impl.spiral

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import com.bumble.appyx.core.state.SavedStateMap
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.datasource.aRoomListRoomSummaryFactory
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.search.GlobalSearchPresenter
import io.element.android.features.home.impl.search.RoomListSearchDataSource
import io.element.android.features.home.impl.search.history.FakeSearchHistoryStore
import io.element.android.features.home.impl.spiral.chats.createChatsPresenter
import io.element.android.features.home.impl.spiral.people.aChatsPeopleSearch
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.test.FakeHomeTabContribution
import io.element.android.libraries.androidutils.filesize.FakeFileSizeFormatter
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.eventformatter.test.FakeRoomLatestEventFormatter
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeSdkPendingTask
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.search.FakeMessageSearchService
import io.element.android.libraries.matrix.test.search.FakeSearchBackfillService
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** The real selector, presenter and global search together. */
class HomeRootRequestsTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `requests that come faster than the compositions end as the last one says`() = runTest {
        val selector = createSelector()
        val state = launchHome(selector)
        selector.showRoot(HomeTab.Chats, isSearchOpen = true)
        runCurrent()
        selector.showRoot(HomeTab.Settings)
        settle()
        assertThat(state.value.isSearchActive).isFalse()
        selector.showRoot(HomeTab.Settings)
        runCurrent()
        selector.showRoot(HomeTab.Chats, isSearchOpen = true)
        settle()
        assertThat(state.value.isSearchActive).isTrue()
        assertThat(state.value.selectedTab).isEqualTo(HomeTab.Chats)
    }

    @Test
    fun `the route to the search keeps an open search and its text, another route closes it`() = runTest {
        val selector = createSelector()
        val state = launchHome(selector)
        selector.showRoot(HomeTab.Chats, isSearchOpen = true)
        settle()
        state.value.roomListState.globalSearchState.queryState.setTextAndPlaceCursorAtEnd("olena")
        selector.showRoot(HomeTab.Chats, isSearchOpen = true)
        settle()
        assertThat(state.value.isSearchActive).isTrue()
        assertThat(state.value.roomListState.globalSearchState.queryState.text.toString()).isEqualTo("olena")
        selector.showRoot(HomeTab.Settings)
        settle()
        assertThat(state.value.isSearchActive).isFalse()
        assertThat(state.value.selectedTab).isEqualTo(HomeTab.Settings)
    }

    @Test
    fun `after the process was killed with the search open a route closes it, and the route to the search keeps it`() = runTest {
        val saved = mapOf("spiral.home.tab" to "Chats", "spiral.home.search" to "olena")
        // Each request is there before Home
        createSelector().let { selector ->
            selector.showRoot(HomeTab.Settings)
            val state = launchHome(selector, saved)
            assertThat(state.value.isSearchActive).isFalse()
        }
        createSelector().let { selector ->
            selector.showRoot(HomeTab.Chats, isSearchOpen = true)
            val state = launchHome(selector, saved)
            assertThat(state.value.isSearchActive).isTrue()
            assertThat(state.value.roomListState.globalSearchState.queryState.text.toString()).isEqualTo("olena")
        }
    }

    private fun createSelector() = DefaultHomeTabSelector(lazyOf(setOf(FakeHomeTabContribution(HomeTab.Settings))))

    /** Without a Compose view nobody else tells the presenter's composition what was written. */
    private fun TestScope.settle() = repeat(3) {
        runCurrent()
        Snapshot.sendApplyNotifications()
        advanceTimeBy(300)
    }

    /** As HomeFlowNode does it. */
    private fun TestScope.launchHome(
        selector: DefaultHomeTabSelector,
        savedStateMap: SavedStateMap? = null,
    ): StateFlow<SpiralHomeState> {
        val globalSearchPresenter = createGlobalSearchPresenter()
        val presenter = SpiralHomePresenter(
            client = FakeMatrixClient(),
            snackbarDispatcher = SnackbarDispatcher(),
            chatsPresenter = createChatsPresenter { aRoomListState(globalSearchState = globalSearchPresenter.present()) },
            tabSelector = selector,
            contributions = emptySet(),
            chatsBadge = aChatsBadge(),
            chatsPeopleSearch = aChatsPeopleSearch(),
        )
        val savedState = SpiralHomeSavedState(savedStateMap).apply { restoreTab(selector) }
        val state = backgroundScope.launchMolecule(RecompositionMode.Immediate) { presenter.present() }
        savedState.restore(state.value)
        backgroundScope.launch { selector.handleRootRequests(state) {} }
        settle()
        return state
    }

    private fun TestScope.createGlobalSearchPresenter() = GlobalSearchPresenter(
        roomListSearchDataSourceFactory = object : RoomListSearchDataSource.Factory {
            override fun create(coroutineScope: CoroutineScope) = RoomListSearchDataSource(
                coroutineScope = coroutineScope,
                roomListService = FakeRoomListService(),
                coroutineDispatchers = testCoroutineDispatchers(),
                roomSummaryFactory = aRoomListRoomSummaryFactory(),
            )
        },
        messageSearchService = FakeMessageSearchService(),
        featureFlagService = FakeFeatureFlagService(initialState = mapOf(FeatureFlags.MessageSearch.key to true)),
        latestEventFormatter = FakeRoomLatestEventFormatter(),
        dateFormatter = FakeDateFormatter(),
        fileSizeFormatter = FakeFileSizeFormatter(),
        permalinkParser = FakePermalinkParser(),
        coroutineDispatchers = testCoroutineDispatchers(),
        matrixClient = FakeMatrixClient(
            searchBackfillService = FakeSearchBackfillService(
                startSearchBackfillLambda = {
                    Result.success(FakeSdkPendingTask(isRunningLambda = { false }, closeLambda = {}))
                },
            ),
        ),
        searchHistoryStore = FakeSearchHistoryStore(),
    )
}
