/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.spiral.chats.ChatsState
import io.element.android.features.home.impl.spiral.people.ChatsPeopleState
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.collections.immutable.ImmutableList

data class SpiralHomeState(
    val selectedTab: HomeTab,
    /** In the order of the bar: Chats always, the others when their modules are there. */
    val tabs: ImmutableList<HomeTabItem>,
    /** Whose avatar the Settings tab is. */
    val currentUser: MatrixUser,
    val chatsState: ChatsState,
    val snackbarMessage: SnackbarMessage?,
    /** «People in Spiral» under the chats of Chats' search (1.0.5): ours, beside Element's search state. */
    val people: ChatsPeopleState,
    val eventSink: (SpiralHomeEvent) -> Unit,
) {
    val roomListState: RoomListState get() = chatsState.roomListState

    val isSearchActive: Boolean = if (roomListState.globalSearchState.isEnabled) {
        roomListState.globalSearchState.isSearchActive
    } else {
        roomListState.searchState.isSearchActive
    }
}
