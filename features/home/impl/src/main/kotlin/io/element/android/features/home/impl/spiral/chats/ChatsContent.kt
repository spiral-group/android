/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.activity.compose.LocalFullyDrawnReporterOwner
import androidx.activity.reportWhenComplete
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.libraries.designsystem.spiral.SpiralLaunchContentReady
import io.element.android.libraries.designsystem.utils.OnVisibleRangeChangeEffect
import io.element.android.libraries.matrix.api.core.RoomId

/** The banner's slot stands before the rows. */
private const val ITEMS_BEFORE_ROWS = 1

/** What leads out of the list. */
@Immutable
internal data class ChatsNavigation(
    val onRoomClick: (RoomId) -> Unit,
    val onRoomSettingsClick: (RoomId) -> Unit,
    val onReportRoomClick: (RoomId) -> Unit,
    val onStartChatClick: () -> Unit,
    val onSetUpRecoveryClick: () -> Unit,
    val onConfirmRecoveryKeyClick: () -> Unit,
    val onLostRecoveryKeyClick: () -> Unit,
)

@Composable
internal fun ChatsContent(
    state: ChatsState,
    navigation: ChatsNavigation,
    lazyListState: LazyListState,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val onBannerAction: (ChatsBanner, ChatsBannerAction) -> Unit = { banner, action -> handleBannerAction(state, navigation, banner, action) }
    // A cold start's logo leaves over the rows or the placeholders, and the launch is fully drawn once the rows are (TTFD); rows
    // with the own assistant's card on top, once it is known, so that it never pushes them down
    SpiralLaunchContentReady(isReady = state.content !is ChatsContentState.WaitingForCache && !state.isAwaitingAssistantInvite)
    ReportFullyDrawnWhenShown(isShown = !state.content.isWaiting && !state.isAwaitingAssistantInvite)
    when (val content = state.content) {
        ChatsContentState.WaitingForCache -> Box(modifier = modifier.fillMaxSize())
        is ChatsContentState.Placeholders -> ChatRowPlaceholders(count = content.count, modifier = modifier)
        is ChatsContentState.Empty -> ChatsEmptyView(
            banner = content.banner,
            onBannerAction = onBannerAction,
            onStartChatClick = navigation.onStartChatClick,
            contentPadding = contentPadding,
            modifier = modifier,
        )
        is ChatsContentState.NoMatches -> ChatsNoMatchesView(
            title = stringResource(content.title),
            message = stringResource(content.message),
            contentPadding = contentPadding,
            modifier = modifier,
        )
        is ChatsContentState.Rooms -> ChatsList(
            content = content,
            state = state,
            navigation = navigation,
            onBannerAction = onBannerAction,
            lazyListState = lazyListState,
            contentPadding = contentPadding,
            modifier = modifier,
        )
    }
}

/**
 * Reports the launch fully drawn once the chats show their rows or their emptiness, and only then: activity-compose's `ReportDrawnWhen`
 * also reports when it leaves the composition, as on a notification's launch where the chats are composed for a moment before the
 * room is pushed over them, which is no chats drawn (cold-start-research.md § 5 row 6).
 */
@Composable
internal fun ReportFullyDrawnWhenShown(isShown: Boolean) {
    val reporter = LocalFullyDrawnReporterOwner.current?.fullyDrawnReporter ?: return
    if (isShown) {
        LaunchedEffect(reporter) {
            // No wait of its own: the reporter reports at the window's next draw
            reporter.reportWhenComplete {}
        }
    }
}

private fun handleBannerAction(
    state: ChatsState,
    navigation: ChatsNavigation,
    banner: ChatsBanner,
    action: ChatsBannerAction,
) = when (action) {
    ChatsBannerAction.Dismiss -> state.eventSink(ChatsEvent.DismissBanner(banner))
    ChatsBannerAction.Secondary -> navigation.onLostRecoveryKeyClick()
    ChatsBannerAction.Primary -> when (banner) {
        ChatsBanner.SetUpRecovery -> navigation.onSetUpRecoveryClick()
        ChatsBanner.ConfirmRecoveryKey -> navigation.onConfirmRecoveryKeyClick()
        ChatsBanner.FullScreenIntentPermission,
        ChatsBanner.BatteryOptimization -> state.eventSink(ChatsEvent.BannerPrimaryClick(banner))
    }
}

@Composable
private fun ChatsList(
    content: ChatsContentState.Rooms,
    state: ChatsState,
    navigation: ChatsNavigation,
    onBannerAction: (ChatsBanner, ChatsBannerAction) -> Unit,
    lazyListState: LazyListState,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    // Never 0 px high, else the list takes the slot for one that isn't on the screen, and a new banner comes above what is seen
    val bannerSlotMinHeight = with(LocalDensity.current) { 1.toDp() }
    OnVisibleRangeChangeEffect(lazyListState) { items ->
        val rows = (items.first - ITEMS_BEFORE_ROWS).coerceAtLeast(0)..items.last - ITEMS_BEFORE_ROWS
        state.eventSink(ChatsEvent.VisibleRowsChanged(rows))
    }
    val latestEventSink by rememberUpdatedState(state.eventSink)
    DisposableEffect(Unit) {
        onDispose { latestEventSink(ChatsEvent.ListHidden) }
    }
    LazyColumn(
        state = lazyListState,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        // Always the first item, so that the rows keep their places: they have no key
        item {
            ChatsBannerSlot(
                banner = content.banner,
                onAction = onBannerAction,
                modifier = Modifier.heightIn(min = bannerSlotMinHeight),
            )
        }
        // Without a key, as Element's list: with one the scroll follows a room that moves to the top
        itemsIndexed(
            items = content.rows,
            contentType = { _, row -> row.summary.displayType },
        ) { index, row ->
            // Another room in this place is another row: what was started on the one, as a screen reader's action, isn't done to the other
            key(row.roomId) {
                ChatsListRow(row = row, state = state, navigation = navigation)
            }
            if (index != content.rows.lastIndex) {
                ChatRowDivider()
            }
        }
    }
}

@Composable
private fun ChatsListRow(
    row: ChatRowState,
    state: ChatsState,
    navigation: ChatsNavigation,
) {
    val listState = state.roomListState
    val onClick = { navigation.onRoomClick(row.roomId) }
    when (row.summary.displayType) {
        RoomSummaryDisplayType.PLACEHOLDER -> ChatRowPlaceholder()
        RoomSummaryDisplayType.ROOM -> ChatRow(
            row = row,
            canReportRoom = listState.canReportRoom,
            onClick = onClick,
            onLongClick = { listState.eventSink(RoomListEvent.ShowContextMenu(row.summary)) },
            onAction = { handleRowAction(it, row.roomId, state, navigation) },
        )
        RoomSummaryDisplayType.INVITE -> if (row.isOwnAssistantInvite) {
            AssistantInviteRow(
                row = row,
                onClick = onClick,
                onStartClick = { listState.eventSink(RoomListEvent.AcceptInvite(row.summary)) },
            )
        } else {
            InviteRow(
                row = row,
                hideAvatars = listState.hideInvitesAvatars,
                onClick = onClick,
                onAcceptClick = { listState.eventSink(RoomListEvent.AcceptInvite(row.summary)) },
                onDeclineClick = { listState.eventSink(RoomListEvent.ShowDeclineInviteMenu(row.summary)) }.takeIf { row.offersDecline },
            )
        }
        RoomSummaryDisplayType.KNOCKED -> KnockRow(row = row, onClick = onClick)
    }
}

private fun handleRowAction(
    action: ChatRowAction,
    roomId: RoomId,
    state: ChatsState,
    navigation: ChatsNavigation,
) {
    val eventSink = state.roomListState.eventSink
    when (action) {
        ChatRowAction.MarkAsRead -> eventSink(RoomListEvent.MarkAsRead(roomId))
        ChatRowAction.MarkAsUnread -> eventSink(RoomListEvent.MarkAsUnread(roomId))
        ChatRowAction.AddFavourite -> eventSink(RoomListEvent.SetRoomIsFavorite(roomId, isFavorite = true))
        ChatRowAction.RemoveFavourite -> eventSink(RoomListEvent.SetRoomIsFavorite(roomId, isFavorite = false))
        ChatRowAction.Settings -> navigation.onRoomSettingsClick(roomId)
        ChatRowAction.Report -> navigation.onReportRoomClick(roomId)
        ChatRowAction.Leave -> eventSink(RoomListEvent.LeaveRoom(roomId, needsConfirmation = true))
    }
}
