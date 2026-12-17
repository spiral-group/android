/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 * Modified 2026 by the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.TimelineRoomInfo
import io.element.android.features.messages.impl.timeline.components.NoSelectionOffset
import io.element.android.features.messages.impl.timeline.components.ReplySwipeIndicator
import io.element.android.features.messages.impl.timeline.components.SELECTION_COLUMN_WIDTH
import io.element.android.features.messages.impl.timeline.components.SelectionIndicator
import io.element.android.features.messages.impl.timeline.components.event.TimelineItemEventContentView
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.features.messages.impl.timeline.model.TimelineItemSelectionData
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLocationContent
import io.element.android.features.messages.impl.timeline.model.event.ensureActiveLiveLocation
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionState
import io.element.android.features.messages.impl.timeline.protection.mustBeProtected
import io.element.android.features.spiralpost.api.LocalSpiralPostSelecting
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.spiral.avatarRipple
import io.element.android.libraries.designsystem.swipe.rememberSwipeableActionsState
import io.element.android.libraries.designsystem.text.toPx
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.toThreadId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.toMatrixUser
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.messages.reply.eventId
import io.element.android.libraries.spiral.timeline.BubbleLayout
import io.element.android.libraries.spiral.timeline.GroupPosition
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import io.element.android.wysiwyg.link.Link
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Font scales from here are what iOS calls the accessibility sizes (inferred mapping, W3 § 15.6). */
internal const val LARGE_TEXT_SCALE = 1.5f

/**
 * A message's row as iOS draws it (W3 § 5, § 6): the bubble on its sender's side, the avatar beside the last bubble of a group, the name
 * in the first, the time and the ticks inside, and under it the reactions, the thread and a failed send's label. Replaces upstream's
 * `TimelineItemEventRow`, whose file stays as it is; the parameters are the same.
 */
@Composable
fun SpiralEventRow(
    event: TimelineItem.Event,
    timelineMode: Timeline.Mode,
    timelineRoomInfo: TimelineRoomInfo,
    timelineProtectionState: TimelineProtectionState,
    displayThreadSummaries: Boolean,
    onEventClick: () -> Unit,
    onGalleryItemClick: ((Int) -> Unit),
    onLongClick: () -> Unit,
    onLinkClick: (Link) -> Unit,
    onLinkLongClick: (Link) -> Unit,
    onUserDataClick: (MatrixUser) -> Unit,
    inReplyToClick: (EventId) -> Unit,
    onReactionClick: (emoji: String, eventId: TimelineItem.Event) -> Unit,
    onReactionLongClick: (emoji: String, eventId: TimelineItem.Event) -> Unit,
    onMoreReactionsClick: (eventId: TimelineItem.Event) -> Unit,
    onSwipeToReply: () -> Unit,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
    selectionData: TimelineItemSelectionData = TimelineItemSelectionData(),
    eventContentView: @Composable (Modifier, (ContentAvoidingLayoutData) -> Unit) -> Unit = { contentModifier, onContentLayoutChange ->
        // Only pass down a custom clickable lambda if the content can be clicked separately
        val onContentClick = onEventClick.takeUnless { event.isWholeContentClickable }
        TimelineItemEventContentView(
            eventId = event.eventId,
            content = event.content,
            timelineProtectionState = timelineProtectionState,
            onContentClick = onContentClick,
            onGalleryItemClick = onGalleryItemClick,
            onLongClick = onLongClick,
            onLinkClick = onLinkClick,
            onLinkLongClick = onLinkLongClick,
            eventSink = eventSink,
            modifier = contentModifier,
            onContentLayoutChange = onContentLayoutChange,
        )
    },
) {
    ReportComposition(RowPart.Row, event.eventId?.value ?: event.id.value)
    val coroutineScope = rememberCoroutineScope()
    val isSelectionToggle = selectionData.isSelectionModeActive && selectionData.canBeSelected
    // As upstream: the selection column opens at the start, and incoming bubbles slide aside for it in the layout phase
    val selectionProgress = selectionData.progress
    val selectionSlide: Density.() -> Int = { (SELECTION_COLUMN_WIDTH * selectionProgress()).roundToPx() }
    val selectionContentOffset: Density.() -> IntOffset = if (event.isMine) {
        NoSelectionOffset
    } else {
        { IntOffset(x = selectionSlide(), y = 0) }
    }
    val selectionIndicatorOffset: Density.() -> IntOffset = {
        IntOffset(x = selectionSlide() - SELECTION_COLUMN_WIDTH.roundToPx() - selectionContentOffset().x, y = 0)
    }
    val onContentClick = if (event.mustBeProtected()) {
        {}
    } else {
        onEventClick
    }
    val canReply = timelineRoomInfo.userHasPermissionToSendMessage && event.canBeRepliedTo
    // The links are looked for only while TalkBack is on: nobody else reaches them as actions
    val links = if (isTalkbackActive()) remember(event.content) { linksIn(event.content) } else persistentListOf()
    val accessibilityActions = rememberAccessibilityActions(
        isEnabled = !isSelectionToggle,
        canReply = canReply,
        links = links,
        onLongClick = onLongClick,
        onSwipeToReply = onSwipeToReply,
        onLinkClick = onLinkClick,
    )
    val position = event.groupPosition.toSpiral()
    val sender = BubbleLayout.sender(position, isMine = event.isMine, isDm = timelineRoomInfo.isDm)
    val isLargeText = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val location = event.content as? TimelineItemLocationContent
    val isSharingLocationNow =
        location?.ensureActiveLiveLocation()?.mode?.let { it is TimelineItemLocationContent.Mode.Live && it.isActive && it.isOwnUser } == true
    val style = remember(event.content, event.inReplyTo, event.threadInfo, event.isMine, timelineMode, isLargeText, isSharingLocationNow) {
        event.bubbleStyle(timelineMode, isLargeText, isSharingLocationNow)
    }

    val content: @Composable (Modifier) -> Unit = { contentModifier ->
        // While its row is the selection's toggle, a screen reader's finger on a post selects the row rather than exploring the post. A row
        // the selection can't take (a post can't be forwarded) stays as it is, as every such row does
        CompositionLocalProvider(LocalSpiralPostSelecting provides isSelectionToggle) {
            SpiralEventRowContent(
                event = event,
                style = style,
                sender = sender,
                timelineMode = timelineMode,
                timelineRoomInfo = timelineRoomInfo,
                timelineProtectionState = timelineProtectionState,
                displayThreadSummaries = displayThreadSummaries,
                selectionData = selectionData,
                selectionIndicatorOffset = selectionIndicatorOffset,
                isSelectionToggle = isSelectionToggle,
                onContentClick = onContentClick,
                onLongClick = onLongClick,
                onUserDataClick = { onUserDataClick(event.senderProfile.toMatrixUser(event.senderId)) },
                inReplyToClick = { event.inReplyTo?.let { inReplyToClick(it.eventId()) } },
                onReactionClick = { emoji -> onReactionClick(emoji, event) },
                onReactionLongClick = { emoji -> onReactionLongClick(emoji, event) },
                onMoreReactionsClick = { onMoreReactionsClick(event) },
                eventSink = eventSink,
                eventContentView = eventContentView,
                modifier = contentModifier,
            )
        }
    }

    // A post's row is a container a screen reader enters: its own stop names the post and carries the message's actions
    val postContent = (event.content as? SpiralPostContent)?.takeIf { event.isSpiralPostContainer(isSelectionToggle) }
    val postLabel = postContent?.let { spiralPostRowLabel(event, it) }
    val openMenuLabel = stringResource(CommonStrings.action_open_context_menu)
    // The row's own stop is a speaking leaf over the whole row, under its content: the timeline's order keeps a leaf, where it leaves out a
    // container that neither merges nor is one, and a swipe from the message above went straight into the post
    SpiralPostRowFrame(
        rowStop = postLabel?.let {
            Modifier.spiralPostRowStop(it, openMenuLabel, accessibilityActions, onTap = onContentClick, onOpenMenu = onLongClick)
        },
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (postLabel != null) Modifier else Modifier.semantics { customActions = accessibilityActions })
                .padding(top = BubbleLayout.topGap(position).dp, bottom = BubbleLayout.ROW_GAP.dp)
        ) {
            if (canReply) {
                val state = rememberSwipeableActionsState()
                val swipeThresholdPx = 40.dp.toPx()
                ReplyThresholdHaptic({ state.offset.floatValue }, swipeThresholdPx)
                SwipeSensitivity(3f) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .offset(selectionContentOffset)
                    ) {
                        Row(modifier = Modifier.matchParentSize()) {
                            ReplySwipeIndicator({ state.offset.floatValue / 120 })
                        }
                        content(
                            Modifier
                                .absoluteOffset { IntOffset(x = state.offset.floatValue.roundToInt(), y = 0) }
                                .draggable(
                                    orientation = Orientation.Horizontal,
                                    enabled = !state.isResettingOnRelease && !isSelectionToggle,
                                    onDragStopped = {
                                        coroutineScope.launch {
                                            if (abs(state.offset.floatValue) > swipeThresholdPx) {
                                                onSwipeToReply()
                                            }
                                            state.resetOffset()
                                        }
                                    },
                                    state = state.draggableState,
                                )
                        )
                    }
                }
            } else {
                content(Modifier.offset(selectionContentOffset))
            }
        }
    }
}

@Composable
private fun SpiralEventRowContent(
    event: TimelineItem.Event,
    style: SpiralBubbleStyle,
    sender: BubbleLayout.Sender,
    timelineMode: Timeline.Mode,
    timelineRoomInfo: TimelineRoomInfo,
    timelineProtectionState: TimelineProtectionState,
    displayThreadSummaries: Boolean,
    selectionData: TimelineItemSelectionData,
    selectionIndicatorOffset: Density.() -> IntOffset,
    isSelectionToggle: Boolean,
    onContentClick: () -> Unit,
    onLongClick: () -> Unit,
    onUserDataClick: () -> Unit,
    inReplyToClick: () -> Unit,
    onReactionClick: (emoji: String) -> Unit,
    onReactionLongClick: (emoji: String) -> Unit,
    onMoreReactionsClick: () -> Unit,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
    eventContentView: @Composable (Modifier, (ContentAvoidingLayoutData) -> Unit) -> Unit,
) {
    // A draft's card state, worked out once for its bubble and the line under it (I6 § 2.5 item 4)
    val draft = event.content as? SpiralDraftContent
    val draftCard = draft?.let { rememberSpiralDraftCard(it) }
    Box(modifier = modifier.fillMaxWidth()) {
        if (selectionData.canBeSelected) {
            SelectionIndicator(
                selected = selectionData.isSelected,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(selectionIndicatorOffset)
                    .padding(start = 16.dp)
                    .size(24.dp),
            )
        }
        // AGENT-PLATFORM: the avatar stands on the bubble without an alignment line, which crashed prefetch (AvatarOnBubbleLayout)
        AvatarOnBubbleLayout(
            isMine = event.isMine,
            avatar = if (sender.hasAvatarColumn) {
                {
                    Box {
                        if (sender.showsAvatar) {
                            Avatar(
                                avatarData = event.senderAvatar,
                                avatarType = AvatarType.User,
                                modifier = Modifier
                                    .testTag(TestTags.timelineItemSenderAvatar)
                                    // Its name says it: TalkBack reads the row's sender once
                                    .clearAndSetSemantics { hideFromAccessibility() }
                                    .clickable(interactionSource = null, indication = avatarRipple(event.senderAvatar.size), onClick = onUserDataClick),
                            )
                        }
                    }
                }
            } else {
                null
            },
            head = {
                val showsNameOutside = sender.showsName && !style.hasSurface
                if (showsNameOutside) {
                    SpiralSenderName(
                        event = event,
                        isInBubble = false,
                        onClick = onUserDataClick,
                        onLongClick = onLongClick,
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .chatBackgroundChip(),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The bubble takes what the failed mark leaves it
                    Box(modifier = Modifier.weight(1f, fill = false)) {
                        CompositionLocalProvider(LocalSpiralDraftCard provides draftCard) {
                            SpiralBubble(
                                event = event,
                                baseStyle = style,
                                showsName = sender.showsName && style.hasSurface,
                                timelineMode = timelineMode,
                                timelineRoomInfo = timelineRoomInfo,
                                timelineProtectionState = timelineProtectionState,
                                onContentClick = onContentClick,
                                onLongClick = onLongClick,
                                onUserDataClick = onUserDataClick,
                                inReplyToClick = inReplyToClick,
                                eventSink = eventSink,
                                eventContentView = eventContentView,
                            )
                        }
                    }
                    if (event.failedToSend) {
                        SpiralSendFailureMark(
                            event = event,
                            eventSink = eventSink,
                            modifier = Modifier.hiddenFromAccessibilityWhile(isSelectionToggle),
                        )
                    }
                }
            },
            tail = {
                // An agent's translation skipped it: one quiet line, no reason and no tap (skipped-translation-marker.md § 5)
                if (event.notTranslated && timelineMode !is Timeline.Mode.PinnedEvents) {
                    SpiralNotTranslatedLine(modifier = Modifier.hiddenFromAccessibilityWhile(isSelectionToggle))
                }
                // A draft's version, or why it can't go, where reactions hang (I6 § 2.5 item 4)
                if (draft != null && draftCard != null) SpiralDraftLine(draft, draftCard)
                if (timelineMode !is Timeline.Mode.PinnedEvents && event.reactionsState.reactions.isNotEmpty()) {
                    SpiralReactions(
                        reactionsState = event.reactionsState,
                        isOutgoing = event.isMine,
                        userCanSendReaction = timelineRoomInfo.userHasPermissionToSendReaction,
                        onReactionClick = onReactionClick,
                        onReactionLongClick = onReactionLongClick,
                        onMoreReactionsClick = onMoreReactionsClick,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                // Only with replies: opening a thread stores an empty summary (W3 § 6.4)
                val threadInfo = (event.threadInfo as? TimelineItemThreadInfo.ThreadRoot)?.takeIf { it.summary.numberOfReplies > 0 }
                if (displayThreadSummaries && timelineMode !is Timeline.Mode.Thread && threadInfo != null) {
                    SpiralThreadSummary(
                        threadInfo = threadInfo,
                        onClick = { event.eventId?.let { eventSink(TimelineEvent.OpenThread(it.toThreadId(), null)) } },
                        modifier = Modifier.hiddenFromAccessibilityWhile(isSelectionToggle),
                    )
                }
                if (event.failedToSend) {
                    SpiralSendFailureLabel(
                        event = event,
                        eventSink = eventSink,
                        modifier = Modifier.hiddenFromAccessibilityWhile(isSelectionToggle),
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (event.isMine) (BubbleLayout.EDGE + BubbleLayout.OTHER_SIDE).dp else BubbleLayout.EDGE.dp,
                    end = if (event.isMine) BubbleLayout.EDGE.dp else (BubbleLayout.EDGE + BubbleLayout.OTHER_SIDE).dp,
                ),
        )
    }
}

internal fun TimelineItemGroupPosition.toSpiral(): GroupPosition = when (this) {
    TimelineItemGroupPosition.None -> GroupPosition.Single
    TimelineItemGroupPosition.First -> GroupPosition.First
    TimelineItemGroupPosition.Middle -> GroupPosition.Middle
    TimelineItemGroupPosition.Last -> GroupPosition.Last
}

/** Hides this element and what is in it from screen readers while [hidden]: the row is a selection toggle then. */
internal fun Modifier.hiddenFromAccessibilityWhile(hidden: Boolean): Modifier = if (hidden) semantics { hideFromAccessibility() } else this

/**
 * The long press and the swipe as TalkBack actions, as upstream: neither gesture is reachable with a screen reader. Then one action per link
 * of the text, named by its text (W3 § 15.5: upstream left links out of reach).
 */
@Composable
private fun rememberAccessibilityActions(
    isEnabled: Boolean,
    canReply: Boolean,
    links: ImmutableList<Link>,
    onLongClick: () -> Unit,
    onSwipeToReply: () -> Unit,
    onLinkClick: (Link) -> Unit,
): List<CustomAccessibilityAction> {
    val messageActionsLabel = stringResource(CommonStrings.common_message_actions)
    val replyLabel = stringResource(CommonStrings.action_reply)
    val latestOnLongClick by rememberUpdatedState(onLongClick)
    val latestOnSwipeToReply by rememberUpdatedState(onSwipeToReply)
    val latestOnLinkClick by rememberUpdatedState(onLinkClick)
    return remember(isEnabled, canReply, links, messageActionsLabel, replyLabel) {
        buildList {
            if (!isEnabled) return@buildList
            add(CustomAccessibilityAction(messageActionsLabel) {
                latestOnLongClick()
                true
            })
            if (canReply) {
                add(CustomAccessibilityAction(replyLabel) {
                latestOnSwipeToReply()
                true
            })
            }
            links.forEach { link ->
                add(CustomAccessibilityAction(link.text) {
                    latestOnLinkClick(link)
                    true
                })
            }
        }
    }
}

/** A tick each time the swipe crosses the distance at which letting go replies (W3 § 15.2; upstream has none). */
@Composable
private fun ReplyThresholdHaptic(offset: () -> Float, thresholdPx: Float) {
    val haptic = LocalHapticFeedback.current
    val latestOffset by rememberUpdatedState(offset)
    LaunchedEffect(thresholdPx) {
        snapshotFlow { abs(latestOffset()) > thresholdPx }
            .distinctUntilChanged()
            .drop(1)
            .filter { isPast -> isPast }
            .collect { haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
    }
}

/** A swipe starts only after [sensitivityFactor] times the touch slop, so a scroll isn't taken for a reply (as upstream). */
@Composable
private fun SwipeSensitivity(sensitivityFactor: Float, content: @Composable () -> Unit) {
    val current = LocalViewConfiguration.current
    CompositionLocalProvider(
        LocalViewConfiguration provides object : ViewConfiguration by current {
            override val touchSlop: Float
                get() = current.touchSlop * sensitivityFactor
        }
    ) {
        content()
    }
}
