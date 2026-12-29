/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.seen

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemReadMarkerModel
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemTypingNotificationModel
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

/**
 * What the live timeline's screen tells "New" (W3 § 3): whether it is at the end, which rows are on screen, and where it opens. The list
 * is hidden by the caller while [SeenState.isListHidden]; this draws the loader over it. An opening row goes right under the list's
 * padding under the header, [topPaddingPx].
 */
@Composable
internal fun BoxScope.TimelineSeenEffects(
    seen: SeenState,
    timelineItems: ImmutableList<TimelineItem>,
    lazyListState: LazyListState,
    isLive: Boolean,
    topPaddingPx: Int,
    ownScrolls: OwnScrolls,
    eventSink: (TimelineEvent) -> Unit,
) {
    val items by rememberUpdatedState(timelineItems)
    val opening by rememberUpdatedState(seen.opening)
    val live by rememberUpdatedState(isLive)
    val sink by rememberUpdatedState(eventSink)
    val endTolerancePx = with(LocalDensity.current) { 1.dp.toPx() }

    LaunchedEffect(lazyListState) {
        snapshotFlow { live && lazyListState.isAtEnd(items, endTolerancePx) }
            .distinctUntilChanged()
            .collect { sink(TimelineEvent.OnAtEnd(it)) }
    }

    // A scroll or a fling ends, the rows change, the opening settles
    LaunchedEffect(lazyListState) {
        snapshotFlow { if (lazyListState.isScrollInProgress || opening != SeenOpening.Settled) null else lazyListState.layoutInfo.visibleRows(items) }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { sink(TimelineEvent.OnVisibleRows(it)) }
    }
    // The person moves the list, by any means: not a scroll of ours
    ReportPersonScrolls(lazyListState, ownScrolls) { sink(TimelineEvent.OnPersonScrolled) }
    // The chat comes back to the front: what is on screen is seen again
    LifecycleResumeEffect(lazyListState) {
        if (!lazyListState.isScrollInProgress && opening == SeenOpening.Settled) {
            sink(TimelineEvent.OnVisibleRows(lazyListState.layoutInfo.visibleRows(items)))
        }
        onPauseOrDispose {}
    }

    LaunchedEffect(seen.opening) {
        val atRow = seen.opening as? SeenOpening.AtRow ?: return@LaunchedEffect
        val index = withTimeoutOrNull(1.seconds) {
            snapshotFlow { items.indexOfFirst { it.identifier() == atRow.id } }.first { it >= 0 }
        }
        val isAwayFromEnd = index != null && lazyListState.placeAtTop(index, topPaddingPx, ownScrolls)
        sink(TimelineEvent.OnOpeningPlaced(isAwayFromEnd = isAwayFromEnd))
        if (isAwayFromEnd) lazyListState.keepAtTop(index, topPaddingPx, ownScrolls)
    }

    if (seen.isLoaderShown) {
        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
    }
}

/**
 * At the newest edge: the newest row at the bottom, at most [tolerancePx] off. A typing row, the only one that may stand below the
 * newest row, doesn't count.
 */
internal fun LazyListState.isAtEnd(items: List<TimelineItem>, tolerancePx: Float): Boolean =
    isAtEnd(firstVisibleItemIndex, firstVisibleItemScrollOffset, items, tolerancePx)

internal fun isAtEnd(firstVisibleIndex: Int, firstVisibleOffset: Int, items: List<TimelineItem>, tolerancePx: Float): Boolean {
    val newestRowIndex = if ((items.firstOrNull() as? TimelineItem.Virtual)?.model is TimelineItemTypingNotificationModel) 1 else 0
    return firstVisibleIndex < newestRowIndex || firstVisibleIndex == newestRowIndex && firstVisibleOffset <= tolerancePx
}

/** The newest row wholly above the list's bottom edge; a fold stands for its newest event. */
internal fun LazyListLayoutInfo.visibleRows(items: List<TimelineItem>): VisibleRows {
    val visible = visibleItemsInfo.sortedBy { it.index }
    val newest = visible.asSequence()
        .filter { it.offset >= 0 }
        .mapNotNull { info ->
            when (val item = items.getOrNull(info.index)) {
                is TimelineItem.Event -> item.id
                is TimelineItem.GroupedEvents -> item.events.lastOrNull()?.id
                is TimelineItem.Virtual, null -> null
            }
        }
        .firstOrNull()
    val markerIndex = items.indexOfFirst { it is TimelineItem.Virtual && it.model == TimelineItemReadMarkerModel }
    val lastVisible = visible.lastOrNull()?.index ?: -1
    return VisibleRows(newestRowId = newest, isMarkerOnScreenOrBelow = markerIndex in 0..lastVisible)
}

/**
 * Puts the row at [index] right under the header, unless it is wholly on screen from the end. Whether the list stands away from the end.
 * The list is reversed: an item's offset is its distance from the bottom. Rows measured late (text, pictures) move it, so it is aligned
 * again until it stands still for two frames, at most ten.
 */
internal suspend fun LazyListState.placeAtTop(index: Int, topPaddingPx: Int, ownScrolls: OwnScrolls): Boolean = ownScrolls.run {
    placeAtTop(index, topPaddingPx)
}

private suspend fun LazyListState.placeAtTop(index: Int, topPaddingPx: Int): Boolean {
    scrollToItem(0)
    val top = layoutInfo.viewportEndOffset - topPaddingPx
    val atEnd = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (atEnd != null && atEnd.offset >= 0 && atEnd.offset + atEnd.size <= top) return false
    scrollToItem(index)
    var stillFrames = 0
    for (frame in 0 until MAX_ALIGNING_FRAMES) {
        if (!alignTop(index, top)) stillFrames++ else stillFrames = 0
        if (stillFrames == 2) break
        withFrameNanos { }
    }
    return true
}

/** Keeps the opening's row under the header for a moment after the list shows, until the person drags it. */
private suspend fun LazyListState.keepAtTop(index: Int, topPaddingPx: Int, ownScrolls: OwnScrolls) {
    val top = layoutInfo.viewportEndOffset - topPaddingPx
    withTimeoutOrNull(KEEPING_AT_TOP) {
        coroutineScope {
            val dragged = async { interactionSource.interactions.first { it is DragInteraction.Start } }
            while (!dragged.isCompleted) {
                // Only the moves are ours: a drag that begins between them is the person's
                if (needsAligning(index, top)) ownScrolls.run { alignTop(index, top) }
                withFrameNanos { }
            }
        }
    }
}

private fun LazyListState.needsAligning(index: Int, top: Int): Boolean {
    val placed = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
    return abs(top - placed.offset - placed.size) > 1
}

/** Whether it had to move. */
private suspend fun LazyListState.alignTop(index: Int, top: Int): Boolean {
    val placed = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
    val gap = top - placed.offset - placed.size
    if (abs(gap) <= 1) return false
    scrollBy(-gap.toFloat())
    return true
}

private const val MAX_ALIGNING_FRAMES = 10
private val KEEPING_AT_TOP = 1.seconds
