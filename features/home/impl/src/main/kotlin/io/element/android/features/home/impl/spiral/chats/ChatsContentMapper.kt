/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import io.element.android.features.home.impl.filters.RoomListFiltersEmptyStateResources
import io.element.android.features.home.impl.roomlist.RoomListContentState
import io.element.android.features.home.impl.roomlist.RoomListState
import kotlinx.collections.immutable.ImmutableList

internal const val PLACEHOLDER_COUNT = 10

/** The list is there, and nothing is in it although no filter is on. */
internal val RoomListState.isListWithoutRooms: Boolean
    get() = (contentState as? RoomListContentState.Rooms)?.summaries?.isEmpty() == true && !filtersState.hasAnyFilterSelected

/**
 * @param rows the rows of Element's list.
 * @param isPlaceholderDue nothing was there for long enough for the placeholders.
 * @param isEmptinessSettled the list was without rooms for long enough not to get them any more: what the account has is hidden, as
 * a space or an invite to one (AD19). The count of rooms that Element's empty state reads has those too.
 */
internal fun RoomListState.toChatsContentState(
    rows: ImmutableList<ChatRowState>,
    isPlaceholderDue: Boolean,
    isEmptinessSettled: Boolean,
): ChatsContentState {
    val waiting = if (isPlaceholderDue) ChatsContentState.Placeholders(PLACEHOLDER_COUNT) else ChatsContentState.WaitingForCache
    return when (val list = contentState) {
        is RoomListContentState.Skeleton -> waiting
        is RoomListContentState.Empty -> ChatsContentState.Empty(banner = list.securityBannerState.toChatsBanner())
        is RoomListContentState.Rooms -> {
            val noMatches = RoomListFiltersEmptyStateResources.fromSelectedFilters(filtersState.selectedFilters(), isSpaceFilterSelected = false)
            when {
                list.summaries.isNotEmpty() -> ChatsContentState.Rooms(banner = list.toChatsBanner(), rows = rows)
                noMatches != null -> ChatsContentState.NoMatches(title = noMatches.title, message = noMatches.subtitle)
                isEmptinessSettled -> ChatsContentState.Empty(banner = list.toChatsBanner())
                else -> waiting
            }
        }
    }
}
