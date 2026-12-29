/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.callstab.impl.CallsContent
import io.element.android.features.callstab.impl.CallsTabEvent
import io.element.android.features.callstab.impl.CallsTabState
import io.element.android.features.hometabs.api.HomeTabReselectionEffect
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList

private const val SCROLL_WITHOUT_ANIMATION_FROM = 10

/** The end is in sight from the third row before it. */
internal const val ROWS_BEFORE_END = 3

private const val OLDER_PLACEHOLDERS = 3
private const val PLACEHOLDERS = 12

/** What the tab does for a row, whichever list it is in. */
@Stable
internal class CallRowActions(
    val onCallBack: (CallRowState, SpiralCall.Kind) -> Unit,
    val onOpenRunningCall: (CallRowState) -> Unit,
    val onOpenChat: (CallRowState) -> Unit,
)

/** The calls, newest on top, and what of the older ones is on its way. */
@Composable
internal fun CallsListView(
    content: CallsContent.Rows,
    state: CallsTabState,
    scope: HomeTabScope,
    actions: CallRowActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    lazyListState: LazyListState = rememberLazyListState(),
    now: () -> Long = SystemClock::elapsedRealtime,
) {
    ScrollToTopEffect(scope, lazyListState)
    val eventSink by rememberUpdatedState(state.eventSink)
    val guard = remember { CallTapGuard(now) }
    val firstId = content.rows.first().id
    // The filter through the Contacts side too, from which the other one can be chosen
    val drawnFilter = rememberSaveable { mutableStateOf(state.filter) }
    val drawnBefore = remember { DrawnBefore(firstId.value) }
    SideEffect {
        guard.onRows(content.rows)
        // A list at its top stays there, and shows the call that just came; another filter's begins at its top
        val isOtherFilter = drawnFilter.value != state.filter
        val isOtherFirst = drawnBefore.first != firstId.value
        when {
            isOtherFilter -> lazyListState.requestScrollToItem(0)
            isOtherFirst && !lazyListState.canScrollBackward -> lazyListState.requestScrollToItem(0)
        }
        drawnBefore.first = firstId.value
        drawnFilter.value = state.filter
    }
    val push = remember { PushAtEnd() }
    LoadMoreEffect(content.hasMore, content.rows.size, lazyListState, push, key = state.filter) { eventSink(CallsTabEvent.LoadMore) }
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(push)
            .testTag(TestTags.spiralCallsList),
        state = lazyListState,
        contentPadding = contentPadding,
    ) {
        callRows(content.rows, state, lazyListState, guard, actions) { eventSink(it) }
        if (content.isReading) {
            item(key = "older", contentType = "older") { OlderCalls() }
        }
    }
}

/** The rows of the list, and of a search. */
internal fun LazyListScope.callRows(
    rows: ImmutableList<CallRowState>,
    state: CallsTabState,
    lazyListState: LazyListState,
    guard: CallTapGuard,
    actions: CallRowActions,
    onEvent: (CallsTabEvent) -> Unit,
) {
    items(rows, key = { it.id.value }, contentType = { "call" }) { row ->
        CallRowView(
            row = row,
            isSelecting = state.isSelecting,
            isSelected = row.id in state.selected,
            onClick = {
                if (state.isSelecting) {
                    onEvent(CallsTabEvent.ToggleSelection(row))
                } else {
                    when (val tap = row.tap) {
                        is SpiralCallTap.CallBack -> if (guard.allowsCall(isScrolling = lazyListState.isScrollInProgress)) actions.onCallBack(row, tap.kind)
                        SpiralCallTap.OpenChat -> if (row.isRunning) actions.onOpenRunningCall(row) else actions.onOpenChat(row)
                    }
                }
            },
            onLongClick = { onEvent(CallsTabEvent.ToggleSelection(row)) },
            // Chosen by its name on the row that has the focus, whatever moves: only a second one is held back
            onCallBack = { kind -> if (guard.allowsNamedCall()) actions.onCallBack(row, kind) },
            onOpenChat = { actions.onOpenChat(row) },
            onDelete = { onEvent(CallsTabEvent.AskToDelete(row)) },
        )
    }
}

/** What the last drawing had on top; not a state, as only the next one asks. */
internal class DrawnBefore(var first: String?)

/** A second tap on the tab. */
@Composable
internal fun ScrollToTopEffect(scope: HomeTabScope, lazyListState: LazyListState) {
    HomeTabReselectionEffect(scope) {
        if (lazyListState.firstVisibleItemIndex > SCROLL_WITHOUT_ANIMATION_FROM) lazyListState.scrollToItem(SCROLL_WITHOUT_ANIMATION_FROM)
        lazyListState.animateScrollToItem(0)
    }
}

/** Whether the finger on the list pushed it past its end: that much of a drag the list has no use for. */
@Stable
internal class PushAtEnd : NestedScrollConnection {
    var isPushed by mutableStateOf(false)

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y < 0) isPushed = true
        return Offset.Zero
    }
}

/**
 * Asks for more once each time the person scrolls to the end, and for nothing else ([EndOfCalls]): each asking has Rust read about a hundred
 * more calls of the server. Not because the list opens with its end in sight, as Rust fills one that is too short to scroll by itself.
 *
 * @param hasMore there are older calls, or there may be.
 * @param rowCount the items before the end: what tells of older calls stands after them.
 * @param lazyListState where the list is.
 * @param push what the finger does at the list's end.
 * @param key another one is another list.
 * @param onLoadMore told once a scroll at most.
 */
@Composable
internal fun LoadMoreEffect(
    hasMore: Boolean,
    rowCount: Int,
    lazyListState: LazyListState,
    push: PushAtEnd,
    key: Any,
    onLoadMore: () -> Unit,
) {
    val latestHasMore by rememberUpdatedState(hasMore)
    val latestRowCount by rememberUpdatedState(rowCount)
    val latestOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(lazyListState, key) {
        val end = EndOfCalls()
        snapshotFlow {
            val lastVisible = lazyListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            ListMoment(
                isScrolling = lazyListState.isScrollInProgress,
                firstRow = lazyListState.firstVisibleItemIndex,
                offset = lazyListState.firstVisibleItemScrollOffset,
                hasMoreAtEnd = latestHasMore && lastVisible != null && lastVisible >= latestRowCount - ROWS_BEFORE_END,
                isPushed = push.isPushed,
            )
        }
            .collect {
                if (end.asksAt(it)) latestOnLoadMore()
                if (!it.isScrolling) push.isPushed = false
            }
    }
}

/** One item, so that its shimmer runs only while it is in sight. */
@Composable
private fun OlderCalls() {
    val alpha = shimmerAlpha()
    Column {
        repeat(OLDER_PLACEHOLDERS) { CallRowPlaceholder(alpha) }
        LoadingOlderCalls()
    }
}

/** «Loading older calls…», while they are. */
@Composable
internal fun LoadingOlderCalls(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(
            text = stringResource(SpiralStrings.screen_calls_loading_older),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
    }
}

/** The rows of a list that is being read: one element to a screen reader, and nothing to scroll. */
@Composable
internal fun CallRowPlaceholders(contentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val label = stringResource(CommonStrings.common_loading)
    val alpha = shimmerAlpha()
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics { contentDescription = label },
        contentPadding = contentPadding,
        userScrollEnabled = false,
    ) {
        items(PLACEHOLDERS) { CallRowPlaceholder(alpha) }
    }
}
