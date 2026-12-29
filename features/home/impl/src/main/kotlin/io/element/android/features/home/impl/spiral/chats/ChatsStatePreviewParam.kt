/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.home.impl.filters.RoomListFilter
import io.element.android.features.home.impl.filters.aRoomListFiltersState
import io.element.android.features.home.impl.filters.selection.FilterSelectionState
import io.element.android.features.home.impl.roomlist.RoomListContentState
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.roomlist.SecurityBannerState
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.roomlist.aRoomsContentState
import io.element.android.features.home.impl.roomlist.aSkeletonContentState
import io.element.android.features.home.impl.roomlist.anEmptyContentState
import kotlinx.collections.immutable.persistentListOf

open class ChatsStatePreviewParam : PreviewParameterProvider<ChatsState> {
    override val values: Sequence<ChatsState>
        get() = sequenceOf(
            aChatsState(),
            aChatsState(aRoomListState(contentState = aSkeletonContentState())),
            aChatsState(aRoomListState(contentState = anEmptyContentState())),
            aChatsState(aRoomListState(contentState = anEmptyContentState(securityBannerState = SecurityBannerState.SetUpRecovery))),
            aChatsState(aRoomListState(contentState = aRoomsContentState(securityBannerState = SecurityBannerState.RecoveryKeyConfirmation))),
            aChatsState(
                aRoomListState(
                    contentState = aRoomsContentState(summaries = persistentListOf()),
                    filtersState = aRoomListFiltersState(
                        filterSelectionStates = listOf(FilterSelectionState(RoomListFilter.Favourites, isSelected = true)),
                    ),
                )
            ),
            // Last, so the earlier cases keep their numbers
            aChatsState(isConnecting = true),
        )
}

internal fun aChatsState(
    roomListState: RoomListState = aRoomListState(),
    content: ChatsContentState = roomListState.toChatsContentState(
        rows = (roomListState.contentState as? RoomListContentState.Rooms)?.toRows(onlinePeople = emptySet()) { it.hasRoomCall } ?: persistentListOf(),
        isPlaceholderDue = true,
        isEmptinessSettled = true,
    ),
    menuRow: ChatRowState? = (roomListState.contextMenu as? RoomListState.ContextMenu.Shown)?.let { menu ->
        (content as? ChatsContentState.Rooms)?.rows?.find { it.roomId == menu.roomId }
    },
    declineMenuWarns: Boolean = false,
    isRecoveryBannerDismissed: Boolean = false,
    isConnecting: Boolean = false,
    isAwaitingAssistantInvite: Boolean = false,
    eventSink: (ChatsEvent) -> Unit = {},
) = ChatsState(
    roomListState = roomListState,
    content = content,
    menuRow = menuRow,
    declineMenuWarns = declineMenuWarns,
    isRecoveryBannerDismissed = isRecoveryBannerDismissed,
    isConnecting = isConnecting,
    isAwaitingAssistantInvite = isAwaitingAssistantInvite,
    eventSink = eventSink,
)
