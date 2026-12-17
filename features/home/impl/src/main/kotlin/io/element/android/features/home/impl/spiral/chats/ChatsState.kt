/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import io.element.android.features.home.impl.roomlist.RoomListState
import kotlinx.collections.immutable.ImmutableList

data class ChatsState(
    /** Element's list, its sheets, filters and search. */
    val roomListState: RoomListState,
    val content: ChatsContentState,
    /** The row of the room whose sheet is open, also when the list doesn't have it any more: a filter can take it out under the sheet. */
    val menuRow: ChatRowState?,
    /** The decline sheet's invite may be the person's own assistant's, which couldn't be told: it says what a decline loses. */
    val declineMenuWarns: Boolean,
    /** Kept through a recreation, see SpiralHomeSavedState. */
    val isRecoveryBannerDismissed: Boolean,
    /** The title says «Connecting…» in place of «Chats» while sync isn't live, from the room header's source (SyncConnection). */
    val isConnecting: Boolean,
    /**
     * The first rows hold an assistant's invite whose owner is still being read, for [assistantInviteWait] at most: the person's own
     * assistant's comes on top as a card. Until then the rows are not taken as drawn, by the cold start's logo nor by its report.
     */
    val isAwaitingAssistantInvite: Boolean,
    val eventSink: (ChatsEvent) -> Unit,
) {
    /** The filters narrow rooms, so they are there when there are rooms. */
    val showsFilters = content is ChatsContentState.Rooms || content is ChatsContentState.NoMatches
}

@Immutable
sealed interface ChatsContentState {
    /** The first frames: nothing is known, and it won't be long. */
    data object WaitingForCache : ChatsContentState

    data class Placeholders(val count: Int) : ChatsContentState

    data class Empty(val banner: ChatsBanner?) : ChatsContentState

    data class Rooms(
        val banner: ChatsBanner?,
        val rows: ImmutableList<ChatRowState>,
    ) : ChatsContentState

    /** The filters leave nothing. */
    data class NoMatches(
        @StringRes val title: Int,
        @StringRes val message: Int,
    ) : ChatsContentState
}
