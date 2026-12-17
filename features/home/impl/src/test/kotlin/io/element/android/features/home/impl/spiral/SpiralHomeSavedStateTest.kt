/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import androidx.compose.foundation.text.input.TextFieldState
import com.bumble.appyx.core.state.MutableSavedStateMapImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.home.impl.search.aGlobalSearchState
import io.element.android.features.home.impl.spiral.chats.aChatsState
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabSelector
import io.element.android.features.hometabs.test.FakeHomeTabContribution
import io.element.android.features.hometabs.test.FakeHomeTabSelector
import io.element.android.tests.testutils.EventsRecorder
import org.junit.Test

class SpiralHomeSavedStateTest {
    @Test
    fun `the tab comes back`() {
        val saved = save(tab = HomeTab.Settings)
        val selector = FakeHomeTabSelector()
        SpiralHomeSavedState(saved).restoreTab(selector)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
    }

    @Test
    fun `the tab is saved by its name`() {
        assertThat(save(tab = HomeTab.Agents).values).contains("Agents")
    }

    @Test
    fun `an unknown tab and an absent one are Chats`() {
        listOf(
            mapOf("spiral.home.tab" to "Spaces"),
            mapOf("spiral.home.tab" to 1),
            emptyMap(),
        ).forEach { saved ->
            val selector = FakeHomeTabSelector(initialTab = HomeTab.Settings)
            SpiralHomeSavedState(saved).restoreTab(selector)
            assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        }
    }

    @Test
    fun `a tab that this build does not have is Chats`() {
        val selector = DefaultHomeTabSelector(lazyOf(setOf(FakeHomeTabContribution(HomeTab.Settings))))
        SpiralHomeSavedState(mapOf("spiral.home.tab" to "Feed")).restoreTab(selector)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
    }

    @Test
    fun `without a saved state the session's tab stays, and nothing is restored`() {
        val selector = FakeHomeTabSelector(initialTab = HomeTab.Settings)
        val events = EventsRecorder<RoomListEvent>(expectEvents = false)
        val searchEvents = EventsRecorder<GlobalSearchEvent>(expectEvents = false)
        with(SpiralHomeSavedState(null)) {
            restoreTab(selector)
            restore(
                aSpiralHomeState(
                    roomListState = aRoomListState(globalSearchState = aGlobalSearchState(eventSink = searchEvents), eventSink = events)
                )
            )
        }
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
    }

    @Test
    fun `the open search comes back with its text`() {
        val saved = save(
            state = aSpiralHomeState(
                roomListState = aRoomListState(
                    globalSearchState = aGlobalSearchState(isSearchActive = true, queryState = TextFieldState("olena")),
                )
            )
        )
        val query = TextFieldState()
        val events = EventsRecorder<GlobalSearchEvent>()
        SpiralHomeSavedState(saved).restore(
            aSpiralHomeState(
                roomListState = aRoomListState(globalSearchState = aGlobalSearchState(queryState = query, eventSink = events))
            )
        )
        events.assertSingle(GlobalSearchEvent.SetSearchVisibility(isVisible = true))
        assertThat(query.text.toString()).isEqualTo("olena")
    }

    @Test
    fun `a closed search stays closed`() {
        val events = EventsRecorder<GlobalSearchEvent>(expectEvents = false)
        SpiralHomeSavedState(save()).restore(
            aSpiralHomeState(roomListState = aRoomListState(globalSearchState = aGlobalSearchState(eventSink = events)))
        )
    }

    @Test
    fun `a dismissed recovery banner stays dismissed, one that was not stays`() {
        listOf(true, false).forEach { isDismissed ->
            val saved = save(state = aSpiralHomeState(chatsState = aChatsState(isRecoveryBannerDismissed = isDismissed)))
            val events = EventsRecorder<RoomListEvent>()
            SpiralHomeSavedState(saved).restore(aSpiralHomeState(roomListState = aRoomListState(eventSink = events)))
            events.assertList(if (isDismissed) listOf(RoomListEvent.DismissBanner) else emptyList())
        }
    }

    private fun save(
        tab: HomeTab = HomeTab.Chats,
        state: SpiralHomeState = aSpiralHomeState(),
    ): Map<String, Any?> {
        val selector: HomeTabSelector = FakeHomeTabSelector(initialTab = tab)
        return MutableSavedStateMapImpl(saverScope = { true })
            .also { SpiralHomeSavedState.save(it, selector, state) }
            .savedState
    }
}
