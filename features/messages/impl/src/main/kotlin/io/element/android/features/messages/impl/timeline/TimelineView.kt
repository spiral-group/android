/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withStarted
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureView
import io.element.android.features.messages.impl.spiral.seen.OwnScrolls
import io.element.android.features.messages.impl.spiral.seen.TimelineSeenEffects
import io.element.android.features.messages.impl.spiral.seen.isAtEnd
import io.element.android.features.messages.impl.spiral.seen.rememberOwnScrolls
import io.element.android.features.messages.impl.spiral.ui.LocalSpiralReadProgress
import io.element.android.features.messages.impl.spiral.ui.SpiralChatBackground // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.stableCallback // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.stableCallback2 // AGENT-PLATFORM
import io.element.android.features.messages.impl.timeline.components.FloatingDateBadgeOverlay
import io.element.android.features.messages.impl.timeline.components.TimelineItemRow
import io.element.android.features.messages.impl.timeline.components.toText
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.aFakeTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.focus.FocusRequestStateView
import io.element.android.features.messages.impl.timeline.model.NewEventState
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemSelectionData
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContentPreviewParam
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionState
import io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState
import io.element.android.libraries.designsystem.atomic.atoms.UnreadIndicatorAtom
import io.element.android.libraries.designsystem.components.dialogs.AlertDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.utils.animateScrollToItemCenter
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spiral.timeline.TimelineJump
import io.element.android.libraries.testtags.TestTag
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.wysiwyg.link.Link
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun TimelineView(
    state: TimelineState,
    timelineProtectionState: TimelineProtectionState,
    onUserDataClick: (MatrixUser) -> Unit,
    onLinkClick: (Link) -> Unit,
    onContentClick: (TimelineItem.Event) -> Unit,
    onGalleryItemClick: ((TimelineItem.Event, Int) -> Unit),
    onMessageLongClick: (TimelineItem.Event) -> Unit,
    onSwipeToReply: (TimelineItem.Event) -> Unit,
    onReactionClick: (emoji: String, TimelineItem.Event) -> Unit,
    onReactionLongClick: (emoji: String, TimelineItem.Event) -> Unit,
    onMoreReactionsClick: (TimelineItem.Event) -> Unit,
    onReadReceiptClick: (TimelineItem.Event) -> Unit,
    onJoinCallClick: (isAudioCall: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    lazyListState: LazyListState = rememberLazyListState(),
    forceJumpToBottomVisibility: Boolean = false,
    forceJumpToReadMarkerVisibility: Boolean = false,
    nestedScrollConnection: NestedScrollConnection = rememberNestedScrollInteropConnection(),
    floatingDateTopOffset: Dp = 0.dp,
) {
    fun clearFocusRequestState() {
        state.eventSink(TimelineEvent.ClearFocusRequestState)
    }

    fun onScrollFinishAt(firstVisibleIndex: Int) {
        state.eventSink(TimelineEvent.OnScrollFinished(firstVisibleIndex))
    }

    fun onFocusEventRender() {
        state.eventSink(TimelineEvent.OnFocusEventRender)
    }

    fun onJumpToLive() {
        state.eventSink(TimelineEvent.JumpToLive)
    }

    fun onFocusOnEvent(eventId: EventId) {
        state.eventSink(TimelineEvent.FocusOnEvent(eventId))
    }

    val view = LocalView.current
    fun inReplyToClick(eventId: EventId) {
        state.eventSink(TimelineEvent.FocusOnEvent(eventId))
    }

    fun onLinkLongClick(link: Link) {
        view.performHapticFeedback(
            HapticFeedbackConstants.LONG_PRESS
        )
        state.eventSink(TimelineEvent.CopyToClipboard(link.url))
    }

    fun prefetchMoreItems() {
        state.eventSink(TimelineEvent.LoadMore(Timeline.PaginationDirection.BACKWARDS))
    }

    val ownScrolls = rememberOwnScrolls() // AGENT-PLATFORM: the timeline's own scrolls aren't the person's
    val isSelectionModeActive = state.isSelectionModeActive
    // Animate once here (shared by every row) rather than per-row: the value is identical for all
    // rows since it only depends on the timeline-wide selection mode.
    val selectionProgress = animateFloatAsState(
        targetValue = if (isSelectionModeActive) 1f else 0f,
        label = "selectionProgress",
    )
    // Hand the rows a reader rather than the value: they read it when they lay out and draw, so a frame of the animation does not recompose every
    // visible row, and the slide cannot desynchronise from the indicator.
    val selectionProgressProvider = remember(selectionProgress) { { selectionProgress.value } }
    fun onToggleSelection(event: TimelineItem.Event) {
        val eventId = event.eventId ?: return
        state.eventSink(TimelineEvent.ToggleSelection(eventId))
    }

    // AGENT-PLATFORM: the rows' callbacks stay the same objects whatever the state, and the read progress is read only by the ticks, so a
    // receipt or a typing change recomposes no row (A15 § 10.2, gate G7)
    val rowOnUserDataClick = stableCallback(onUserDataClick)
    val rowOnLinkClick = stableCallback(onLinkClick)
    val rowOnLinkLongClick = stableCallback(::onLinkLongClick)
    val rowOnContentClick = stableCallback { event: TimelineItem.Event ->
        if (state.canSelect(event)) onToggleSelection(event) else onContentClick(event)
    }
    val rowOnGalleryItemClick = stableCallback2(onGalleryItemClick)
    val rowOnLongClick = stableCallback { event: TimelineItem.Event ->
        if (state.canSelect(event)) onToggleSelection(event) else onMessageLongClick(event)
    }
    val rowInReplyToClick = stableCallback(::inReplyToClick)
    val rowOnReactionClick = stableCallback2(onReactionClick)
    val rowOnReactionLongClick = stableCallback2(onReactionLongClick)
    val rowOnMoreReactionsClick = stableCallback(onMoreReactionsClick)
    val rowOnReadReceiptClick = stableCallback(onReadReceiptClick)
    val rowOnSwipeToReply = stableCallback(onSwipeToReply)
    val rowOnJoinCallClick = stableCallback(onJoinCallClick)
    val rowEventSink = stableCallback<TimelineEvent.TimelineItemEvent>(state.eventSink)
    val readProgress = rememberUpdatedState(state.readProgress)

    // Animate alpha when timeline is first displayed, to avoid flashes or glitching when viewing rooms
    AnimatedVisibility(visible = true, enter = fadeIn()) {
        val composeLocalTimelineEventRendererConfig = remember(
            state.useNewTimelineEventRenderer,
            state.timelineRoomInfo.currentUserId,
            state.timelineFontScale,
        ) {
            ComposeLocalTimelineEventRendererConfig(
                isComposeRendererEnabled = state.useNewTimelineEventRenderer,
                currentUserId = state.timelineRoomInfo.currentUserId,
                fontScale = state.timelineFontScale,
            )
        }
        // AGENT-PLATFORM: Spiral's timeline keeps its own scrolling and draws no item animations (areTimelineAnimationsEnabled is not read)
        ProvideTimelineEventRendererConfig(composeLocalTimelineEventRendererConfig) {
        CompositionLocalProvider(
            LocalSpiralReadProgress provides readProgress, // AGENT-PLATFORM
        ) {
            SpiralChatBackground(modifier) {
                // AGENT-PLATFORM: the room's background picture and the bubbles' inks (W3 § 6.1)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (state.seen.isListHidden) 0f else 1f) // AGENT-PLATFORM: hidden until it stands where it opens (W3 § 3.7)
                        .nestedScroll(nestedScrollConnection)
                        .testTag(TestTags.timeline),
                    state = lazyListState,
                    reverseLayout = true,
                    contentPadding = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues() +
                        PaddingValues(top = TIMELINE_TOP_PADDING, bottom = 8.dp), // AGENT-PLATFORM: named, the opening reads it
                ) {
                    items(
                        items = state.timelineItems,
                        contentType = { timelineItem -> timelineItem.contentType() },
                        key = { timelineItem -> timelineItem.identifier() },
                    ) { timelineItem ->
                        TimelineItemRow(
                            timelineItem = timelineItem,
                            timelineMode = state.timelineMode,
                            timelineRoomInfo = state.timelineRoomInfo,
                            timelineProtectionState = timelineProtectionState,
                            isLastOutgoingMessage = state.isLastOutgoingMessage(timelineItem.identifier()),
                            focusedEventId = state.focusedEventId,
                            displayThreadSummaries = state.displayThreadSummaries,
                            selectionData = TimelineItemSelectionData(
                                isSelectionModeActive = isSelectionModeActive,
                                progress = selectionProgressProvider,
                                isSelected = state.isSelected(timelineItem),
                                canBeSelected = state.canSelect(timelineItem),
                            ),
                            // AGENT-PLATFORM: stable callbacks (A15 § 10.2)
                            onUserDataClick = rowOnUserDataClick,
                            onLinkClick = rowOnLinkClick,
                            onLinkLongClick = rowOnLinkLongClick,
                            onContentClick = rowOnContentClick,
                            onGalleryItemClick = rowOnGalleryItemClick,
                            onLongClick = rowOnLongClick,
                            inReplyToClick = rowInReplyToClick,
                            onReactionClick = rowOnReactionClick,
                            onReactionLongClick = rowOnReactionLongClick,
                            onMoreReactionsClick = rowOnMoreReactionsClick,
                            onReadReceiptClick = rowOnReadReceiptClick,
                            onSwipeToReply = rowOnSwipeToReply,
                            onJoinCallClick = rowOnJoinCallClick,
                            eventSink = rowEventSink,
                        )
                    }
                }

                FocusRequestStateView(
                    focusRequestState = state.focusRequestState,
                    onClearFocusRequestState = ::clearFocusRequestState
                )

                // AGENT-PLATFORM: what the screen tells "New" (W3 § 3)
                if (state.seen.isTracking) {
                    TimelineSeenEffects(
                        seen = state.seen,
                        timelineItems = state.timelineItems,
                        lazyListState = lazyListState,
                        isLive = state.isLive,
                        topPaddingPx = with(LocalDensity.current) { TIMELINE_TOP_PADDING.roundToPx() },
                        ownScrolls = ownScrolls,
                        eventSink = state.eventSink,
                    )
                }

                TimelinePrefetchingHelper( // AGENT-PLATFORM: inside Spiral's timeline box
                    lazyListState = lazyListState,
                    prefetch = ::prefetchMoreItems
                )

                PaginateNearLoadingIndicators( // AGENT-PLATFORM: inside Spiral's timeline box
                    lazyListState = lazyListState,
                    timelineItems = state.timelineItems,
                    onPaginate = { direction -> state.eventSink(TimelineEvent.LoadMore(direction)) },
                )

                TimelineScrollHelper(
                    hasAnyEvent = state.hasAnyEvent,
                    lazyListState = lazyListState,
                    forceJumpToBottomVisibility = forceJumpToBottomVisibility,
                    forceJumpToReadMarkerVisibility = forceJumpToReadMarkerVisibility,
                    newEventState = state.newEventState,
                    isLive = state.isLive,
                    focusRequestState = state.focusRequestState,
                    jumpToUnread = state.jumpToUnread,
                    hasNewBelow = state.seen.hasNewBelow, // AGENT-PLATFORM
                    ownScrolls = ownScrolls, // AGENT-PLATFORM
                    followsOnlyAtEnd = state.seen.isTracking, // AGENT-PLATFORM
                    timelineItems = state.timelineItems, // AGENT-PLATFORM
                    onScrollFinishAt = ::onScrollFinishAt,
                    onJumpToLive = ::onJumpToLive,
                    onFocusEventRender = ::onFocusEventRender,
                    onFocusOnEvent = ::onFocusOnEvent,
                )

                FloatingDateBadgeOverlay(
                    lazyListState = lazyListState,
                    timelineItems = state.timelineItems,
                    isLive = state.isLive,
                    topOffset = floatingDateTopOffset,
                    ownScrolls = ownScrolls, // AGENT-PLATFORM
                )
            }
        }
        }
    }

    ResolveVerifiedUserSendFailureView(state = state.resolveVerifiedUserSendFailureState)

    MessageShieldDialog(state)
}

@Composable
private fun MessageShieldDialog(state: TimelineState) {
    val messageShield = state.messageShieldDialogData ?: return
    AlertDialog(
        content = messageShield.toText(),
        onDismiss = { state.eventSink.invoke(TimelineEvent.HideShieldDialog) },
    )
}

@Composable
private fun TimelinePrefetchingHelper(
    lazyListState: LazyListState,
    prefetch: () -> Unit,
) {
    val latestPrefetch by rememberUpdatedState(prefetch)

    LaunchedEffect(Unit) {
        // We're using snapshot flows for these because using `LaunchedEffect` with `derivedState` doesn't seem to be responsive enough
        val firstVisibleItemIndexFlow = snapshotFlow { lazyListState.firstVisibleItemIndex }
        val visibleItemsCountFlow = snapshotFlow { lazyListState.layoutInfo.visibleItemsInfo.size }
        val totalItemsCountFlow = snapshotFlow { lazyListState.layoutInfo.totalItemsCount }
        val isScrollingFlow = snapshotFlow { lazyListState.isScrollInProgress }
            // This value changes too frequently, so we debounce it to avoid unnecessary prefetching. It's the equivalent of a conditional 'throttleLatest'
            .conflate()
            .transform { isScrolling ->
                emit(isScrolling)
                if (isScrolling) delay(100.milliseconds)
            }

        val isCloseToStartOfLoadedTimelineFlow = combine(
            visibleItemsCountFlow,
            totalItemsCountFlow,
            firstVisibleItemIndexFlow,
        ) { visibleItemsCount, totalItemsCount, firstVisibleItemIndex ->
            firstVisibleItemIndex + visibleItemsCount >= totalItemsCount - 40
        }

        // If we have no timeline items, we need to back paginate to load some messages. This usually happens on all timelines except for live ones.
        // This automatic pagination was previously done by the SDK, and we received a `Reset` update, but now we need to do it ourselves.
        val isEmptyTimelineFlow = totalItemsCountFlow.map { it == 0 }

        combine(
            isCloseToStartOfLoadedTimelineFlow.distinctUntilChanged(),
            isScrollingFlow.distinctUntilChanged(),
            isEmptyTimelineFlow,
        ) { needsPrefetch, isScrolling, isEmptyAndNeedsBackPagination ->
            isEmptyAndNeedsBackPagination || needsPrefetch && isScrolling
        }
            .distinctUntilChanged()
            .collectLatest { needsPrefetch ->
                if (needsPrefetch) {
                    Timber.d("Prefetching pagination with ${lazyListState.layoutInfo.totalItemsCount} items")
                    latestPrefetch()
                }
            }
    }
}

@Composable
private fun BoxScope.TimelineScrollHelper(
    hasAnyEvent: Boolean,
    lazyListState: LazyListState,
    newEventState: NewEventState,
    isLive: Boolean,
    forceJumpToBottomVisibility: Boolean,
    forceJumpToReadMarkerVisibility: Boolean,
    focusRequestState: FocusRequestState,
    jumpToUnread: JumpToUnreadState,
    hasNewBelow: Boolean, // AGENT-PLATFORM: the dot (W3 § 3.8)
    ownScrolls: OwnScrolls, // AGENT-PLATFORM: what isn't the person's scroll
    followsOnlyAtEnd: Boolean, // AGENT-PLATFORM: a row from others is followed only at the end (W3 § 3.8)
    timelineItems: ImmutableList<TimelineItem>, // AGENT-PLATFORM
    onScrollFinishAt: (Int) -> Unit,
    onJumpToLive: () -> Unit,
    onFocusEventRender: () -> Unit,
    onFocusOnEvent: (EventId) -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val isScrollFinished by remember { derivedStateOf { !lazyListState.isScrollInProgress } }
    // AGENT-PLATFORM: in the room's live timeline, only at the end: the button shows whenever it isn't (W3 § 3.8)
    val latestFollowsOnlyAtEnd by rememberUpdatedState(followsOnlyAtEnd)
    val latestTimelineItems by rememberUpdatedState(timelineItems)
    val latestIsLive by rememberUpdatedState(isLive)
    val endTolerancePx = with(LocalDensity.current) { 1.dp.toPx() }
    val canAutoScroll by remember {
        derivedStateOf {
            if (latestFollowsOnlyAtEnd) {
                latestIsLive && lazyListState.isAtEnd(latestTimelineItems, endTolerancePx)
            } else {
                lazyListState.firstVisibleItemIndex < 3 && isLive
            }
        }
    }
    val isJumpToUnreadVisible by remember(jumpToUnread, forceJumpToReadMarkerVisibility) {
        derivedStateOf {
            if (forceJumpToReadMarkerVisibility) return@derivedStateOf true
            when (val jtu = jumpToUnread) {
                JumpToUnreadState.Hidden -> false
                // Marker is outside the loaded window — we have no on-screen anchor, so just show.
                is JumpToUnreadState.OutOfWindow -> true
                // Marker is in the loaded window — hide once it's scrolled into the visible range.
                is JumpToUnreadState.InWindow -> {
                    val lastVisibleIndex = lazyListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
                    jtu.index > lastVisibleIndex
                }
            }
        }
    }
    val isJumpToBottomVisible = !canAutoScroll || forceJumpToBottomVisibility || !isLive
    var jumpToLiveHandled by remember { mutableStateOf(true) }

    /**
     * @param force If true, scroll to the bottom even if the user is already seeing the most recent item.
     * This fixes the issue where the user is seeing typing notification and so the read receipt is not sent
     * when a new message comes in.
     */
    fun scrollToBottom(force: Boolean) {
        coroutineScope.launch {
            // AGENT-PLATFORM: not the person's scroll
            ownScrolls.run {
                // AGENT-PLATFORM: a far jump cuts to a little short of the end, then animates (W3 § 3.8)
                val shown = lazyListState.layoutInfo.visibleItemsInfo.let { (it.firstOrNull()?.index ?: 0)..(it.lastOrNull()?.index ?: 0) }
                val cut = TimelineJump.cutTo(shown, target = 0)
                if (cut != null) lazyListState.scrollToItem(cut)
                if (force || cut != null || lazyListState.firstVisibleItemIndex != 0) {
                    lazyListState.animateScrollToItem(0)
                }
            }
        }
    }

    fun jumpToBottom() {
        if (isLive) {
            scrollToBottom(force = false)
        } else {
            jumpToLiveHandled = false
            onJumpToLive()
        }
    }

    fun jumpToReadMarker() {
        when (val jtu = jumpToUnread) {
            JumpToUnreadState.Hidden -> Unit
            is JumpToUnreadState.InWindow -> coroutineScope.launch {
                ownScrolls.run { lazyListState.animateScrollToItemCenter(jtu.index) } // AGENT-PLATFORM
            }
            is JumpToUnreadState.OutOfWindow -> onFocusOnEvent(jtu.eventId)
        }
    }

    LaunchedEffect(jumpToLiveHandled, isLive) {
        if (!jumpToLiveHandled && isLive) {
            ownScrolls.run { lazyListState.scrollToItem(0) } // AGENT-PLATFORM
            jumpToLiveHandled = true
        }
    }

    val latestOnFocusEventRender by rememberUpdatedState(onFocusEventRender)
    LaunchedEffect(focusRequestState) {
        if (focusRequestState is FocusRequestState.Success && focusRequestState.isIndexed && !focusRequestState.rendered) {
            // AGENT-PLATFORM: a far jump cuts first (W3 § 3.8)
            val shown = lazyListState.layoutInfo.visibleItemsInfo.let { (it.firstOrNull()?.index ?: 0)..(it.lastOrNull()?.index ?: 0) }
            ownScrolls.run {
                TimelineJump.cutTo(shown, focusRequestState.index)?.let { lazyListState.scrollToItem(it) }
                lazyListState.animateScrollToItemCenter(focusRequestState.index)
            }
            latestOnFocusEventRender()
        }
    }

    LaunchedEffect(canAutoScroll, newEventState) {
        val shouldScrollToBottom = isScrollFinished && when (newEventState) {
            is NewEventState.FromOther -> canAutoScroll
            NewEventState.FromMe -> true
            NewEventState.None -> false
        }
        if (shouldScrollToBottom) {
            scrollToBottom(force = true)
        }
    }

    val latestOnScrollFinishAt by rememberUpdatedState(onScrollFinishAt) // AGENT-PLATFORM: the report waits for a started screen
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(isScrollFinished, hasAnyEvent) {
        if (isScrollFinished && hasAnyEvent) {
            // Notify the parent composable about the first visible item index when scrolling finishes. // AGENT-PLATFORM
            // The report waits until the screen is at least started, so that events received while the app is not visible (for instance
            // after a sync triggered by a push while the phone is locked) are not marked as read.
            lifecycle.withStarted {
                latestOnScrollFinishAt(lazyListState.firstVisibleItemIndex)
            }
        }
    }

    Column(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 24.dp, bottom = 16.dp)
    ) {
        JumpToPositionButton(
            icon = CompoundIcons.ChevronUp(),
            contentDescription = stringResource(id = CommonStrings.a11y_jump_to_unread_messages),
            modifier = Modifier.padding(bottom = 12.dp),
            isVisible = isJumpToUnreadVisible,
            hasUnread = true,
            onClick = ::jumpToReadMarker,
            testTag = TestTags.jumpToUnreadButton,
        )
        // Reserves space for the jump to bottom button so the jump to unread button above
        // stays in the same position regardless of whether the jump to bottom button is visible.
        Box(modifier = Modifier.size(36.dp)) {
            // AGENT-PLATFORM: the dot is "New" below, said with the button (W3 § 3.8)
            val jumpToBottom = stringResource(id = CommonStrings.a11y_jump_to_bottom)
            val newMessages = stringResource(id = CommonStrings.a11y_notifications_new_messages)
            JumpToPositionButton(
                icon = CompoundIcons.ChevronDown(),
                contentDescription = if (hasNewBelow) "$jumpToBottom, $newMessages" else jumpToBottom, // AGENT-PLATFORM
                isVisible = isJumpToBottomVisible,
                hasUnread = hasNewBelow, // AGENT-PLATFORM
                onClick = ::jumpToBottom,
                testTag = TestTags.jumpToBottomButton,
                dotAlignment = Alignment.BottomCenter,
            )
        }
    }
}

@Composable
private fun JumpToPositionButton(
    icon: ImageVector,
    contentDescription: String,
    isVisible: Boolean,
    hasUnread: Boolean,
    onClick: () -> Unit,
    testTag: TestTag,
    modifier: Modifier = Modifier,
    dotAlignment: Alignment = Alignment.TopCenter,
) {
    AnimatedVisibility(
        modifier = modifier,
        visible = isVisible,
        enter = scaleIn(animationSpec = tween(220), initialScale = 0.8f) + fadeIn(animationSpec = tween(220)),
        exit = scaleOut(animationSpec = tween(180), targetScale = 0.8f) + fadeOut(animationSpec = tween(180)),
    ) {
        Box {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(color = ElementTheme.colors.bgCanvasDefault, shape = CircleShape)
                    .clip(CircleShape)
                    .border(1.dp, ElementTheme.colors.borderDisabled, CircleShape)
                    // AGENT-PLATFORM: no "Mark as read" on a long press (W3 § 3.8): m.fully_read follows what was seen
                    .clickable(
                        interactionSource = null,
                        indication = ripple(focusRingShape = CircleShape),
                        onClick = onClick,
                    )
                    .testTag(testTag),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    modifier = Modifier.size(24.dp),
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = ElementTheme.colors.iconSecondary,
                )
            }
            val dotYOffset = if (dotAlignment == Alignment.BottomCenter) 4.dp else (-4).dp
            if (hasUnread) {
                UnreadIndicatorAtom(
                    modifier = Modifier
                        .align(dotAlignment)
                        .offset { IntOffset(x = 0, y = dotYOffset.roundToPx()) },
                    border = BorderStroke(2.dp, ElementTheme.colors.bgCanvasDefault),
                    count = 0,
                )
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun TimelineViewPreview(
    @PreviewParameter(TimelineItemEventContentPreviewParam::class) content: TimelineItemEventContent
) = ElementPreview {
    val timelineItems = aTimelineItemList(content)
    val timelineEvents = timelineItems.filterIsInstance<TimelineItem.Event>()
    val lastEventIdFromMe = timelineEvents.firstOrNull { it.isMine }?.eventId
    val lastEventIdFromOther = timelineEvents.firstOrNull { !it.isMine }?.eventId
    CompositionLocalProvider(
        LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories(),
    ) {
        TimelineView(
            state = aTimelineState(
                timelineItems = timelineItems,
                timelineRoomInfo = aTimelineRoomInfo(
                    pinnedEventIds = listOfNotNull(lastEventIdFromMe, lastEventIdFromOther)
                ),
                focusedEventIndex = 0,
            ),
            timelineProtectionState = aTimelineProtectionState(),
            onUserDataClick = {},
            onLinkClick = {},
            onContentClick = {},
            onMessageLongClick = {},
            onSwipeToReply = {},
            onReactionClick = { _, _ -> },
            onReactionLongClick = { _, _ -> },
            onJoinCallClick = {},
            onMoreReactionsClick = {},
            onReadReceiptClick = {},
            onGalleryItemClick = { _, _ -> },
            forceJumpToBottomVisibility = true,
        )
    }
}

@PreviewsDayNight
@Composable
internal fun TimelineViewSelectionModePreview() = ElementPreview {
    val timelineItems = aTimelineItemList(aTimelineItemTextContent())
    val selectedEventId = checkNotNull(timelineItems.filterIsInstance<TimelineItem.Event>().first { SelectionAction.Forward.canApplyTo(it) }.eventId)
    CompositionLocalProvider(
        LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories(),
    ) {
        TimelineView(
            state = aTimelineState(
                timelineItems = timelineItems,
                selectionState = SelectionState.Active(SelectionAction.Forward, persistentSetOf(selectedEventId)),
            ),
            timelineProtectionState = aTimelineProtectionState(),
            onUserDataClick = {},
            onLinkClick = {},
            onContentClick = {},
            onMessageLongClick = {},
            onSwipeToReply = {},
            onReactionClick = { _, _ -> },
            onReactionLongClick = { _, _ -> },
            onJoinCallClick = {},
            onMoreReactionsClick = {},
            onReadReceiptClick = {},
            onGalleryItemClick = { _, _ -> },
            forceJumpToBottomVisibility = true,
        )
    }
}

// The jump-to-unread FAB's indicator is always rendered when the FAB is visible — in
// production the FAB only appears when unread content exists above. So `hasUnreadAbove`
// here only varies the scroll-target state, not the upper indicator's visibility.
@Composable
private fun TimelineViewWithReadMarker(
    hasUnreadAbove: Boolean,
    hasUnreadBelow: Boolean,
) {
    val timelineItems = persistentListOf<TimelineItem>(
        aTimelineItemEvent(isMine = false),
        aTimelineItemEvent(isMine = false),
        aTimelineItemEvent(isMine = true),
        aTimelineItemEvent(isMine = false),
        aTimelineItemEvent(isMine = false),
        aTimelineItemEvent(isMine = false),
    )
    CompositionLocalProvider(
        LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories(),
    ) {
        TimelineView(
            state = aTimelineState(
                timelineItems = timelineItems,
                displayJumpToUnread = true,
                // Index points past the loaded items, mirroring the real-world state the FAB
                // represents: the user has scrolled past the read marker, so it's no longer in
                // view. The actual scroll target doesn't matter for a static preview.
                jumpToUnread = if (hasUnreadAbove) JumpToUnreadState.InWindow(timelineItems.size) else JumpToUnreadState.Hidden,
                newEventState = if (hasUnreadBelow) NewEventState.FromOther else NewEventState.None,
            ),
            timelineProtectionState = aTimelineProtectionState(),
            onUserDataClick = {},
            onLinkClick = {},
            onContentClick = {},
            onGalleryItemClick = { _, _ -> },
            onMessageLongClick = {},
            onSwipeToReply = {},
            onReactionClick = { _, _ -> },
            onReactionLongClick = { _, _ -> },
            onMoreReactionsClick = {},
            onReadReceiptClick = {},
            forceJumpToBottomVisibility = true,
            forceJumpToReadMarkerVisibility = true,
            onJoinCallClick = { },
        )
    }
}

@PreviewsDayNight
@Composable
internal fun TimelineViewWithReadMarkerJumpToUnreadIndicatorOnlyPreview() = ElementPreview {
    TimelineViewWithReadMarker(hasUnreadAbove = false, hasUnreadBelow = false)
}

@PreviewsDayNight
@Composable
internal fun TimelineViewWithReadMarkerBothIndicatorsPreview() = ElementPreview {
    TimelineViewWithReadMarker(hasUnreadAbove = true, hasUnreadBelow = true)
}

// AGENT-PLATFORM: the room under the header
private val TIMELINE_TOP_PADDING = 64.dp
