/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.spiral.ui.SpiralCallTileRow
import io.element.android.features.messages.impl.spiral.ui.SpiralEventRow // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.SpiralGeneratingRow
import io.element.android.features.messages.impl.spiral.ui.SpiralNoticeRow
import io.element.android.features.messages.impl.spiral.ui.SpiralWelcomeRow
import io.element.android.features.messages.impl.spiral.ui.isSpiralPostContainer // AGENT-PLATFORM
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.TimelineRoomInfo
import io.element.android.features.messages.impl.timeline.components.event.TimelineItemEventContentView
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemSelectionData
import io.element.android.features.messages.impl.timeline.model.event.RtcNotificationState
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralGeneratingContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAttachmentsContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContentWithAttachment
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLegacyCallInviteContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLocationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRtcNotificationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContent
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionState
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.libraries.designsystem.colors.gradientSubtleColors
import io.element.android.libraries.designsystem.modifiers.onKeyboardContextMenuAction
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.toPx
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import io.element.android.wysiwyg.link.Link
import java.util.Locale
import kotlin.time.DurationUnit

@Composable
internal fun TimelineItemRow(
    timelineItem: TimelineItem,
    timelineMode: Timeline.Mode,
    timelineRoomInfo: TimelineRoomInfo,
    isLastOutgoingMessage: Boolean,
    timelineProtectionState: TimelineProtectionState,
    focusedEventId: EventId?,
    displayThreadSummaries: Boolean,
    selectionData: TimelineItemSelectionData,
    onUserDataClick: (MatrixUser) -> Unit,
    onLinkClick: (Link) -> Unit,
    onLinkLongClick: (Link) -> Unit,
    onContentClick: (TimelineItem.Event) -> Unit,
    onGalleryItemClick: (TimelineItem.Event, Int) -> Unit,
    onLongClick: (TimelineItem.Event) -> Unit,
    inReplyToClick: (EventId) -> Unit,
    onReactionClick: (key: String, TimelineItem.Event) -> Unit,
    onReactionLongClick: (key: String, TimelineItem.Event) -> Unit,
    onMoreReactionsClick: (TimelineItem.Event) -> Unit,
    onReadReceiptClick: (TimelineItem.Event) -> Unit,
    onJoinCallClick: (isAudioCall: Boolean) -> Unit,
    onSwipeToReply: (TimelineItem.Event) -> Unit,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
    animateSizeChanges: Boolean = true,
    eventContentView: @Composable (TimelineItem.Event, Modifier, (ContentAvoidingLayoutData) -> Unit) -> Unit =
        { event, contentModifier, onContentLayoutChange ->
            TimelineItemEventContentView(
                eventId = event.eventId,
                content = event.content,
                timelineProtectionState = timelineProtectionState,
                onContentClick = { onContentClick(event) },
                onGalleryItemClick = { index -> onGalleryItemClick(event, index) },
                onLongClick = { onLongClick(event) },
                onLinkClick = onLinkClick,
                onLinkLongClick = onLinkLongClick,
                eventSink = eventSink,
                modifier = contentModifier,
                onContentLayoutChange = onContentLayoutChange,
            )
        },
) {
    val isSelectionModeActive = selectionData.isSelectionModeActive
    val backgroundModifier = when {
        timelineItem.isEvent(focusedEventId) && !isSelectionModeActive -> {
            // AGENT-PLATFORM: the name is inside the bubble now, so the highlight starts at the row's own top (A15 § 7.3)
            val focusedEventOffset = 2.dp
            Modifier.focusedEvent(focusedEventOffset)
        }
        else -> {
            Modifier
        }
    }
    val selectableEvent = (timelineItem as? TimelineItem.Event)?.takeIf { selectionData.canBeSelected }
    Box(modifier = modifier.then(backgroundModifier)) {
        TimelineItemRowContent(
            modifier = Modifier.fillMaxWidth(),
            selectionData = selectionData,
            timelineItem = timelineItem,
            timelineMode = timelineMode,
            timelineRoomInfo = timelineRoomInfo,
            timelineProtectionState = timelineProtectionState,
            isLastOutgoingMessage = isLastOutgoingMessage,
            focusedEventId = focusedEventId,
            displayThreadSummaries = displayThreadSummaries,
            onUserDataClick = onUserDataClick,
            onLinkClick = onLinkClick,
            onLinkLongClick = onLinkLongClick,
            onContentClick = onContentClick,
            onGalleryItemClick = onGalleryItemClick,
            onLongClick = onLongClick,
            inReplyToClick = inReplyToClick,
            onReactionClick = onReactionClick,
            onReactionLongClick = onReactionLongClick,
            onMoreReactionsClick = onMoreReactionsClick,
            onReadReceiptClick = onReadReceiptClick,
            onJoinCallClick = onJoinCallClick,
            onSwipeToReply = onSwipeToReply,
            eventSink = eventSink,
            animateSizeChanges = animateSizeChanges,
            eventContentView = eventContentView,
        )
        if (isSelectionModeActive) {
            // In selection mode the whole row toggles selection.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable(enabled = selectionData.canBeSelected, role = Role.Checkbox) {
                        if (selectableEvent != null) {
                            onContentClick(selectableEvent)
                        }
                    }
                    .semantics { hideFromAccessibility() }
            )
        }
    }
}

/** Width reserved for the selection indicator : the row content slides by this amount. */
internal val SELECTION_COLUMN_WIDTH = 36.dp

@Suppress("LongMethod")
@Composable
private fun TimelineItemRowContent(
    timelineItem: TimelineItem,
    timelineMode: Timeline.Mode,
    timelineRoomInfo: TimelineRoomInfo,
    isLastOutgoingMessage: Boolean,
    timelineProtectionState: TimelineProtectionState,
    focusedEventId: EventId?,
    displayThreadSummaries: Boolean,
    onUserDataClick: (MatrixUser) -> Unit,
    onLinkClick: (Link) -> Unit,
    onLinkLongClick: (Link) -> Unit,
    onContentClick: (TimelineItem.Event) -> Unit,
    onGalleryItemClick: (TimelineItem.Event, Int) -> Unit,
    onLongClick: (TimelineItem.Event) -> Unit,
    inReplyToClick: (EventId) -> Unit,
    onReactionClick: (key: String, TimelineItem.Event) -> Unit,
    onReactionLongClick: (key: String, TimelineItem.Event) -> Unit,
    onMoreReactionsClick: (TimelineItem.Event) -> Unit,
    onReadReceiptClick: (TimelineItem.Event) -> Unit,
    onJoinCallClick: (isAudioCall: Boolean) -> Unit,
    onSwipeToReply: (TimelineItem.Event) -> Unit,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
    selectionData: TimelineItemSelectionData = TimelineItemSelectionData(),
    animateSizeChanges: Boolean = true,
    eventContentView: @Composable (TimelineItem.Event, Modifier, (ContentAvoidingLayoutData) -> Unit) -> Unit,
) {
    Box(modifier) {
        when (timelineItem) {
            is TimelineItem.Virtual -> {
                TimelineItemVirtualRow(
                    virtual = timelineItem,
                    timelineRoomInfo = timelineRoomInfo,
                    eventSink = eventSink,
                )
            }
            is TimelineItem.Event -> {
                when (timelineItem.content) {
                    is SpiralNoticeContent -> SpiralNoticeRow( // AGENT-PLATFORM: a card, not a message (W3 § 10.3)
                        event = timelineItem,
                        content = timelineItem.content,
                        ownUserId = timelineRoomInfo.currentUserId,
                        onOpenProfile = { onUserDataClick(MatrixUser(it)) },
                    )
                    is SpiralWelcomeContent -> SpiralWelcomeRow(event = timelineItem, content = timelineItem.content) // AGENT-PLATFORM
                    is SpiralGeneratingContent -> SpiralGeneratingRow(event = timelineItem, content = timelineItem.content) // AGENT-PLATFORM
                    is SpiralCallTileContent -> SpiralCallTileRow( // AGENT-PLATFORM: on the caller's side, not a message (W3 § 9)
                        event = timelineItem,
                        content = timelineItem.content,
                        // Join hides by this device, not the account: my other device in the call is no reason to hide it here
                        isInCallHere = (timelineRoomInfo.roomCallState as? RoomCallState.OnGoing)?.isUserLocallyInTheCall == true,
                        onCall = onJoinCallClick,
                    )
                    is TimelineItemStateContent, is TimelineItemLegacyCallInviteContent, is SpiralToolRowContent -> { // AGENT-PLATFORM: a state row
                        TimelineItemStateEventRow(
                            event = timelineItem,
                            isLastOutgoingMessage = isLastOutgoingMessage,
                            timelineRoomInfo = timelineRoomInfo,
                            onClick = { onContentClick(timelineItem) },
                            onReadReceiptsClick = onReadReceiptClick,
                            onLongClick = { onLongClick(timelineItem) },
                            timelineProtectionState = timelineProtectionState,
                            eventSink = eventSink,
                        )
                    }
                    is TimelineItemRtcNotificationContent -> {
                        when (timelineItem.content.state) {
                            is RtcNotificationState.Active -> ActiveCallTimelineItemView(
                                timelineRoomInfo = timelineRoomInfo,
                                event = timelineItem,
                                state = timelineItem.content.state,
                                isLastOutgoingMessage = isLastOutgoingMessage,
                                onLongClick = onLongClick,
                                onReadReceiptsClick = onReadReceiptClick,
                                onJoinCallClick = onJoinCallClick,
                            )
                            is RtcNotificationState.Started, is RtcNotificationState.Declined ->
                                TimelineItemCallNotifyView(
                                    timelineRoomInfo = timelineRoomInfo,
                                    event = timelineItem,
                                    content = timelineItem.content,
                                    state = timelineItem.content.state,
                                    isLastOutgoingMessage = isLastOutgoingMessage,
                                    onLongClick = onLongClick,
                                    onReadReceiptsClick = onReadReceiptClick,
                                )
                        }
                    }
                    is TimelineItemTextBasedContent,
                    is TimelineItemEventContentWithAttachment,
                    is TimelineItemAttachmentsContent,
                    is TimelineItemGalleryContent,
                    is TimelineItemEncryptedContent,
                    is TimelineItemLocationContent,
                    is TimelineItemPollContent,
                    TimelineItemRedactedContent,
                    TimelineItemUnknownContent,
                    // AGENT-PLATFORM: Spiral's message rows, in its bubble
                    is SpiralCallSummaryContent,
                    is SpiralPostContent,
                    is SpiralDraftContent -> {
                        val a11yVoiceMessage = stringResource(CommonStrings.a11y_voice_message)
                        val isSelectionToggle = selectionData.isSelectionModeActive && selectionData.canBeSelected
                        // AGENT-PLATFORM: a post's row is a container a screen reader enters (TalkBack inside a live post): not merged here,
                        // its own stop and actions are SpiralEventRow's
                        val isPostContainer = timelineItem.isSpiralPostContainer(isSelectionToggle)
                        SpiralEventRow( // AGENT-PLATFORM: Spiral's bubble and row (W3 § 5, § 6)
                            modifier = Modifier
                                .semantics(mergeDescendants = !isPostContainer) {
                                    // AGENT-PLATFORM: a post's container is not merged; its stop is SpiralEventRow's
                                    if (isPostContainer) return@semantics
                                    contentDescription = if (timelineItem.content is TimelineItemVoiceContent) {
                                        val voiceMessageText = String.format(
                                            Locale.getDefault(),
                                            a11yVoiceMessage,
                                            timelineItem.content.duration.toString(DurationUnit.MINUTES),
                                        )
                                        "${timelineItem.safeSenderName}, $voiceMessageText"
                                    } else {
                                        timelineItem.safeSenderName
                                    }
                                    if (isSelectionToggle) {
                                        toggleableState = ToggleableState(selectionData.isSelected)
                                    }
                                    // For Polls, allow the answers to be traversed by Talkback
                                    isTraversalGroup = timelineItem.content is TimelineItemPollContent ||
                                        timelineItem.failedToSend ||
                                        timelineItem.messageShield != null
                                    // TODO Also set to true when the event has link(s)
                                }
                                // Custom clickable that applies over the whole item for accessibility
                                .then(
                                    when {
                                        !isTalkbackActive() || isPostContainer -> Modifier // AGENT-PLATFORM: a post's container acts itself
                                        // While selecting, the row only toggles the selection. The context menu cannot be opened, so the long press
                                        // that opens it is neither offered nor advertised.
                                        isSelectionToggle -> Modifier.clickable { onContentClick(timelineItem) }
                                        else -> Modifier
                                            .combinedClickable(
                                                onClick = { onContentClick(timelineItem) },
                                                onLongClick = { onLongClick(timelineItem) },
                                                onLongClickLabel = stringResource(CommonStrings.action_open_context_menu),
                                            )
                                            .onKeyboardContextMenuAction { onLongClick(timelineItem) }
                                    }
                                ),
                            event = timelineItem,
                            timelineMode = timelineMode,
                            timelineRoomInfo = timelineRoomInfo,
                            timelineProtectionState = timelineProtectionState,
                            displayThreadSummaries = displayThreadSummaries,
                            onEventClick = { onContentClick(timelineItem) },
                            onLongClick = { onLongClick(timelineItem) },
                            onLinkClick = onLinkClick,
                            onLinkLongClick = onLinkLongClick,
                            onUserDataClick = onUserDataClick,
                            inReplyToClick = inReplyToClick,
                            onReactionClick = onReactionClick,
                            onReactionLongClick = onReactionLongClick,
                            onMoreReactionsClick = onMoreReactionsClick,
                            onSwipeToReply = { onSwipeToReply(timelineItem) },
                            onGalleryItemClick = { index -> onGalleryItemClick(timelineItem, index) },
                            eventSink = eventSink,
                            selectionData = selectionData,
                            eventContentView = { contentModifier, onContentLayoutChange ->
                                eventContentView(timelineItem, contentModifier, onContentLayoutChange)
                            },
                        )
                    }
                }
            }
            is TimelineItem.GroupedEvents -> {
                TimelineItemGroupedEventsRow(
                    timelineItem = timelineItem,
                    timelineMode = timelineMode,
                    timelineRoomInfo = timelineRoomInfo,
                    timelineProtectionState = timelineProtectionState,
                    isLastOutgoingMessage = isLastOutgoingMessage,
                    focusedEventId = focusedEventId,
                    displayThreadSummaries = displayThreadSummaries,
                    onClick = onContentClick,
                    onLongClick = onLongClick,
                    inReplyToClick = inReplyToClick,
                    onUserDataClick = onUserDataClick,
                    onLinkClick = onLinkClick,
                    onLinkLongClick = onLinkLongClick,
                    onReactionClick = onReactionClick,
                    onReactionLongClick = onReactionLongClick,
                    onMoreReactionsClick = onMoreReactionsClick,
                    onReadReceiptClick = onReadReceiptClick,
                    eventSink = eventSink,
                    animateExpansion = animateSizeChanges,
                )
            }
        }
    }
}

@Suppress("ModifierComposable")
@Composable
private fun Modifier.focusedEvent(
    focusedEventOffset: Dp,
): Modifier {
    val highlightedLineColor = ElementTheme.colors.borderAccentSubtle
    val gradientColors = gradientSubtleColors()
    val verticalOffset = focusedEventOffset.toPx()
    val verticalRatio = 0.7f
    return drawWithCache {
        val brush = Brush.verticalGradient(
            colors = gradientColors,
            endY = size.height * verticalRatio,
        )
        onDrawBehind {
            drawRect(
                brush,
                topLeft = Offset(0f, verticalOffset),
                size = Size(size.width, size.height * verticalRatio)
            )
            drawLine(
                highlightedLineColor,
                start = Offset(0f, verticalOffset),
                end = Offset(size.width, verticalOffset)
            )
        }
    }.padding(top = 4.dp)
}

@PreviewsDayNight
@Composable
internal fun FocusedEventPreview() = ElementPreview {
    Box(
        modifier = Modifier
            .padding(16.dp)
            .fillMaxWidth()
            .height(160.dp)
            .focusedEvent(0.dp),
    )
}
