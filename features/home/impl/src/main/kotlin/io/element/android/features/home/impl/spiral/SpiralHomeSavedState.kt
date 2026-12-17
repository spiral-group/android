/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.bumble.appyx.core.state.MutableSavedStateMap
import com.bumble.appyx.core.state.SavedStateMap
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabSelector

private const val KEY_TAB = "spiral.home.tab"
private const val KEY_SEARCH = "spiral.home.search"
private const val KEY_RECOVERY_BANNER_DISMISSED = "spiral.home.recoveryBannerDismissed"

/**
 * What of Home comes back after the activity is recreated or the process is killed: the tab, the open search with its text, and
 * that the recovery banner was dismissed (W10 § 1.14). The presenters live in a Molecule, which saves nothing. The scroll of each
 * tab comes back with the composition.
 */
internal class SpiralHomeSavedState(
    private val savedStateMap: SavedStateMap?,
) {
    /** To call before the presenter starts, so that the first frame is the right tab. Nothing saved keeps the session's tab. */
    fun restoreTab(selector: HomeTabSelector) {
        val map = savedStateMap ?: return
        val name = map[KEY_TAB]
        selector.select(HomeTab.entries.find { it.name == name } ?: HomeTab.Chats)
    }

    fun restore(state: SpiralHomeState) {
        val map = savedStateMap ?: return
        if (map[KEY_RECOVERY_BANNER_DISMISSED] == true) {
            state.roomListState.eventSink(RoomListEvent.DismissBanner)
        }
        val query = map[KEY_SEARCH] as? String
        if (query != null) {
            with(state.roomListState.globalSearchState) {
                eventSink(GlobalSearchEvent.SetSearchVisibility(isVisible = true))
                queryState.setTextAndPlaceCursorAtEnd(query)
            }
        }
    }

    companion object {
        fun save(
            map: MutableSavedStateMap,
            selector: HomeTabSelector,
            state: SpiralHomeState,
        ) {
            // By name: the order of the tabs is the bar's, and can change
            map[KEY_TAB] = selector.selected.value.name
            map[KEY_RECOVERY_BANNER_DISMISSED] = state.chatsState.isRecoveryBannerDismissed
            with(state.roomListState.globalSearchState) {
                if (isSearchActive) {
                    map[KEY_SEARCH] = queryState.text.toString()
                }
            }
        }
    }
}
