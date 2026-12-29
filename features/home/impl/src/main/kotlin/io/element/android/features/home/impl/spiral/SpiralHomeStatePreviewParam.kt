/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.roomlist.RoomListStatePreviewParam
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.roomlist.aRoomsContentState
import io.element.android.features.home.impl.roomlist.generateRoomListRoomSummaryList
import io.element.android.features.home.impl.spiral.chats.ChatsState
import io.element.android.features.home.impl.spiral.chats.aChatsState
import io.element.android.features.home.impl.spiral.people.ChatsPeopleState
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList

open class SpiralHomeStatePreviewParam : PreviewParameterProvider<SpiralHomeState> {
    override val values: Sequence<SpiralHomeState>
        get() = sequenceOf(
            aSpiralHomeState(),
            aSpiralHomeState(tabs = aHomeTabItemList(listOf(HomeTab.Chats, HomeTab.Settings), badgeCount = 5)),
            aSpiralHomeState(roomListState = aRoomListState(contentState = aRoomsContentState(summaries = manyRooms()))),
            aSpiralHomeState(snackbarMessage = SnackbarMessage(CommonStrings.common_verification_complete)),
            aSpiralHomeState(selectedTab = HomeTab.Agents),
        ) + RoomListStatePreviewParam().values.map { aSpiralHomeState(roomListState = it) }
}

private fun manyRooms(): ImmutableList<RoomListRoomSummary> = generateRoomListRoomSummaryList()

internal fun aSpiralHomeState(
    selectedTab: HomeTab = HomeTab.Chats,
    tabs: ImmutableList<HomeTabItem> = aHomeTabItemList(),
    currentUser: MatrixUser = aMatrixUser(),
    roomListState: RoomListState = aRoomListState(),
    chatsState: ChatsState = aChatsState(roomListState = roomListState),
    snackbarMessage: SnackbarMessage? = null,
    people: ChatsPeopleState = ChatsPeopleState.None,
    eventSink: (SpiralHomeEvent) -> Unit = {},
) = SpiralHomeState(
    selectedTab = selectedTab,
    tabs = tabs,
    currentUser = currentUser,
    chatsState = chatsState,
    snackbarMessage = snackbarMessage,
    people = people,
    eventSink = eventSink,
)
