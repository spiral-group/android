/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.spiral.chats

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.filters.RoomListFilter
import io.element.android.features.home.impl.filters.RoomListFiltersEvent
import io.element.android.features.home.impl.filters.RoomListFiltersState
import io.element.android.features.home.impl.filters.aRoomListFiltersState
import io.element.android.features.home.impl.filters.selection.DefaultFilterSelectionStrategy
import io.element.android.features.home.impl.filters.selection.FilterSelectionState
import io.element.android.features.home.impl.filters.selection.FilterSelectionStrategy
import io.element.android.features.home.impl.roomlist.RoomListContentState
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.roomlist.aRoomsContentState
import io.element.android.features.home.impl.roomlist.aSkeletonContentState
import io.element.android.features.home.impl.roomlist.anEmptyContentState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test

class ChatsFiltersTest : RobolectricTest() {
    @Test
    fun `the menu has five filters, in their order`() = runAndroidComposeUiTest<ComponentActivity> {
        setFilters(DefaultFilterSelectionStrategy())
        openMenu()
        val nodes = onAllNodes(isToggleable()).fetchSemanticsNodes()
        assertThat(nodes.map { it.config[SemanticsProperties.Text].single().text })
            .containsExactly("Unread", activity!!.getString(R.string.screen_roomlist_filter_favourites), "People", "Rooms", "Invites")
            .inOrder()
        assertThat(nodes.map { it.config[SemanticsProperties.Role] }.distinct()).containsExactly(Role.Checkbox)
    }

    @Test
    fun `filters that go together are chosen without closing the menu, the others can't be`() = runAndroidComposeUiTest<ComponentActivity> {
        val strategy = DefaultFilterSelectionStrategy()
        setFilters(strategy)
        openMenu()
        item("People").assertIsOff().performClick()
        waitForIdle()
        item("People").assertIsOn()
        item("Rooms").assertIsNotEnabled()
        item("Invites").assertIsNotEnabled()
        item("Unread").assertIsEnabled().performClick()
        waitForIdle()
        item("Unread").assertIsOn()
        assertThat(strategy.selected()).containsExactly(RoomListFilter.People, RoomListFilter.Unread)
        item("People").performClick()
        waitForIdle()
        item("Rooms").assertIsEnabled()
        assertThat(strategy.selected()).containsExactly(RoomListFilter.Unread)
    }

    @Test
    fun `the button says which filters are on`() = runAndroidComposeUiTest<ComponentActivity> {
        val strategy = DefaultFilterSelectionStrategy()
        setFilters(strategy)
        assertThat(filterButton().fetchSemanticsNode().config.contains(SemanticsProperties.StateDescription)).isFalse()
        strategy.toggle(RoomListFilter.Rooms)
        strategy.toggle(RoomListFilter.Unread)
        waitForIdle()
        assertThat(filterButton().fetchSemanticsNode().config[SemanticsProperties.StateDescription]).isEqualTo("Unread, Rooms")
    }

    @Test
    fun `a filter in use is removed by its token, or with all of them`() = runAndroidComposeUiTest<ComponentActivity> {
        val strategy = DefaultFilterSelectionStrategy()
        strategy.toggle(RoomListFilter.Rooms)
        strategy.toggle(RoomListFilter.Unread)
        strategy.toggle(RoomListFilter.Favourites)
        setFilters(strategy)
        token("Unread").assertHeightIsAtLeast(48.dp).performClick()
        waitForIdle()
        assertThat(strategy.selected()).containsExactly(RoomListFilter.Rooms, RoomListFilter.Favourites)
        token("Unread").assertDoesNotExist()
        onNodeWithText(activity!!.getString(R.string.screen_roomlist_clear_filters)).performClick()
        waitForIdle()
        assertThat(strategy.selected()).isEmpty()
        token("Rooms").assertDoesNotExist()
        onNodeWithText(activity!!.getString(R.string.screen_roomlist_clear_filters)).assertDoesNotExist()
    }

    @Test
    fun `a second tap on the last token, while it leaves, does not choose its filter again`() = runAndroidComposeUiTest<ComponentActivity> {
        val strategy = DefaultFilterSelectionStrategy().apply { toggle(RoomListFilter.Unread) }
        setFilters(strategy)
        val center = token("Unread").fetchSemanticsNode().boundsInRoot.center
        mainClock.autoAdvance = false
        repeat(2) {
            onRoot().performTouchInput { click(center) }
            mainClock.advanceTimeBy(64)
        }
        assertThat(strategy.selected()).isEmpty()
        // It is still there to look at, and not to a screen reader
        token("Unread").assertDoesNotExist()
        mainClock.autoAdvance = true
        waitForIdle()
        assertThat(strategy.selected()).isEmpty()
    }

    @Test
    fun `nothing to filter shows no filter, and no token of one that is on`() {
        listOf(aSkeletonContentState(), anEmptyContentState()).forEach { content ->
            runAndroidComposeUiTest<ComponentActivity> {
                setFilters(DefaultFilterSelectionStrategy().apply { toggle(RoomListFilter.Unread) }, content)
                filterButton().assertDoesNotExist()
                token("Unread").assertDoesNotExist()
                onNodeWithContentDescription(activity!!.getString(CommonStrings.action_search)).assertIsDisplayed()
            }
        }
    }

    @Test
    fun `nothing left by the filters keeps them in reach`() = runAndroidComposeUiTest<ComponentActivity> {
        setFilters(
            DefaultFilterSelectionStrategy().apply { toggle(RoomListFilter.Invites) },
            aRoomsContentState(summaries = persistentListOf()),
        )
        onNodeWithText(activity!!.getString(R.string.screen_roomlist_filter_invites_empty_state_title)).assertIsDisplayed()
        token("Invites").assertIsDisplayed()
        filterButton().assertIsDisplayed()
    }

    private fun FilterSelectionStrategy.selected() = filterSelectionStates.value.filter { it.isSelected }.map { it.filter }

    private fun AndroidComposeUiTest<ComponentActivity>.filterButton() =
        onNodeWithContentDescription(activity!!.getString(SpiralStrings.screen_roomlist_filter_menu_title))

    private fun AndroidComposeUiTest<ComponentActivity>.openMenu() {
        filterButton().performClick()
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.item(name: String) = onNode(isToggleable().and(hasText(name)))

    private fun AndroidComposeUiTest<ComponentActivity>.token(name: String) =
        onNodeWithContentDescription(activity!!.getString(SpiralStrings.a11y_roomlist_remove_filter, name))

    private fun AndroidComposeUiTest<ComponentActivity>.setFilters(
        strategy: FilterSelectionStrategy,
        content: RoomListContentState = aRoomsContentState(),
    ) = setSafeContent {
        val filters by strategy.filterSelectionStates.collectAsState()
        ChatsTabUnderTest(
            aChatsState(aRoomListState(contentState = content, filtersState = filters.toState(strategy)))
        )
    }

    /** As RoomListFiltersPresenter does it. */
    private fun Set<FilterSelectionState>.toState(strategy: FilterSelectionStrategy): RoomListFiltersState = aRoomListFiltersState(
        filterSelectionStates = toImmutableList(),
        eventSink = { event ->
            when (event) {
                RoomListFiltersEvent.ClearSelectedFilters -> strategy.clear()
                is RoomListFiltersEvent.ToggleFilter -> strategy.toggle(event.filter)
            }
        },
    )
}
