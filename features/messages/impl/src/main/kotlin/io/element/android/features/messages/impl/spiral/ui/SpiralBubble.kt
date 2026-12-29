/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.element.android.compound.theme.BubbleInk
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.ProvideBubbleInk
import io.element.android.compound.theme.ProvideCanvasColor
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.TimelineRoomInfo
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAttachmentsContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStickerContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContent
import io.element.android.features.messages.impl.timeline.model.event.captionOrNull
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionState
import io.element.android.libraries.designsystem.components.EqualWidthColumn
import io.element.android.libraries.designsystem.modifiers.onKeyboardContextMenuAction
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.messageFromOtherBackground
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.mediaSources
import io.element.android.libraries.matrix.ui.media.contentvalidation.collectOverallState
import io.element.android.libraries.matrix.ui.media.contentvalidation.rememberEventContentValidationState
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToView
import io.element.android.libraries.matrix.ui.messages.reply.content
import io.element.android.libraries.matrix.ui.messages.reply.eventId
import io.element.android.libraries.spiral.timeline.BubbleLayout
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayout
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import io.element.android.libraries.ui.utils.text.detect

/**
 * The bubble's shape: the board's corner, with the smaller one at the sender's side, bottom (AD39), or a card's. The same on every bubble
 * of a group, as iOS has no per-position shapes; right to left mirrors it with the layout.
 */
internal fun BubbleLayout.Corners.toShape(): Shape = RoundedCornerShape(topStart.dp, topEnd.dp, bottomEnd.dp, bottomStart.dp)

/** The one shadow, under the same corners as the shape. */
@Composable
private fun Modifier.chatElevation(corners: BubbleLayout.Corners, isCovered: Boolean): Modifier =
    chatElevation(corners.topStart.dp, corners.topEnd.dp, corners.bottomEnd.dp, corners.bottomStart.dp, isCovered)

/**
 * The bubble: its fill (blue when own, the chat surface or Compound's incoming grey otherwise), its one shadow on the picture, the click
 * and long press over all of it, and inside it the name, the thread mark, the quote and the content with the time (W3 § 6.1).
 */
@Composable
internal fun SpiralBubble(
    event: TimelineItem.Event,
    baseStyle: SpiralBubbleStyle,
    showsName: Boolean,
    timelineMode: Timeline.Mode,
    timelineRoomInfo: TimelineRoomInfo,
    timelineProtectionState: TimelineProtectionState,
    onContentClick: () -> Unit,
    onLongClick: () -> Unit,
    onUserDataClick: () -> Unit,
    inReplyToClick: () -> Unit,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
    eventContentView: @Composable (Modifier, (ContentAvoidingLayoutData) -> Unit) -> Unit,
) {
    val corners = remember(event.isMine, baseStyle.isCard) { BubbleLayout.corners(event.isMine, baseStyle.isCard) }
    val shape = remember(corners) { corners.toShape() }
    val validation by rememberEventContentValidationState(eventId = event.eventId, needsValidation = event.content.isMedia).collectOverallState()
    // A blocked picture is a card in a bubble on its sender's side; an album's tiles say it each
    val isBlocked = event.content !is TimelineItemGalleryContent && event.content !is TimelineItemAttachmentsContent &&
        validation.hasError() && event.content.isMedia
    val style = if (isBlocked) baseStyle.blocked(event.isMine) else baseStyle
    val isPictureDrawn = LocalChatBackgroundDrawn.current
    val colors = ElementTheme.colors
    val spiral = ElementTheme.spiralColors
    val ink = style.ink
    val hasSurface = style.hasSurface
    val fill: Color? = when {
        !hasSurface -> null
        ink == BubbleInk.Solid -> spiral.ownBubble
        // A hollow bubble keeps its text off the picture
        ink == BubbleInk.Hollow -> if (isPictureDrawn) spiral.chatBackgroundSurface.copy(alpha = HOLLOW_FILL) else null
        isPictureDrawn -> spiral.chatBackgroundSurface
        else -> colors.messageFromOtherBackground
    }
    val border: Color? = when {
        ink == BubbleInk.Hollow -> spiral.ownBubble.copy(alpha = HOLLOW_OUTLINE)
        else -> null
    }
    // Clipping to four different corners costs a budget phone's GPU as much as the shadows (benchmark/timeline/BASELINE.md), and a text
    // keeps clear of them: it is cut at the bubble's straight edges, its fill is drawn in the shape, and the ripple over it is clipped to it
    val isClipped = event.content !is TimelineItemTextBasedContent
    val presses = if (isClipped) null else remember { MutableInteractionSource() }
    val clickable = when {
        // A post's bubble takes a finger's tap and long press without a clickable's merging, the same with any service on or none
        event.content is SpiralPostContent -> Modifier.spiralPostBubbleTouch(onClick = onContentClick, onLongClick = onLongClick)
        isTalkbackActive() -> Modifier
        else -> Modifier
            .combinedClickable(
                onClick = onContentClick,
                onLongClick = onLongClick,
                indication = if (isClipped) ripple() else null,
                interactionSource = presses,
            )
            .onKeyboardContextMenuAction(onLongClick)
    }
    Box(
        modifier = modifier
            .then(if (event.content !is TimelineItemStickerContent || hasSurface) Modifier.chatElevation(corners, isCovered = fill?.alpha == 1f) else Modifier)
            .then(if (isClipped) Modifier.clip(shape) else Modifier.clipToBounds())
            .then(if (fill != null) Modifier.background(fill, if (isClipped) RectangleShape else shape) else Modifier)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .testTag(TestTags.messageBubble)
            .then(clickable),
    ) {
        ProvideBubbleInk(ink, isOnChatSurface = ink == BubbleInk.None && fill == spiral.chatBackgroundSurface) {
            SpiralBubbleBody(
                event = event,
                style = style,
                isBlocked = isBlocked,
                showsName = showsName,
                ink = ink,
                timelineMode = timelineMode,
                timelineRoomInfo = timelineRoomInfo,
                timelineProtectionState = timelineProtectionState,
                onUserDataClick = onUserDataClick,
                onLongClick = onLongClick,
                inReplyToClick = inReplyToClick,
                eventSink = eventSink,
                eventContentView = eventContentView,
            )
        }
        if (presses != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(shape)
                    .indication(presses, ripple())
            )
        }
    }
}

@Composable
private fun SpiralBubbleBody(
    event: TimelineItem.Event,
    style: SpiralBubbleStyle,
    isBlocked: Boolean,
    showsName: Boolean,
    ink: BubbleInk,
    timelineMode: Timeline.Mode,
    timelineRoomInfo: TimelineRoomInfo,
    timelineProtectionState: TimelineProtectionState,
    onUserDataClick: () -> Unit,
    onLongClick: () -> Unit,
    inReplyToClick: () -> Unit,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    eventContentView: @Composable (Modifier, (ContentAvoidingLayoutData) -> Unit) -> Unit,
) {
    val inReplyTo = event.inReplyTo
    val reachesEdges = style.pictureReachesEdges && !isBlocked
    val postFit = spiralPostFit(event.content, hasQuote = inReplyTo != null)
    // A post reaches the edges below its header, but its header keeps a text's insets (iOS: a post isn't `pictureReachesEdges`)
    val hasPictureHeader = reachesEdges && postFit == SpiralPostFit.Alone
    // What sits with a picture keeps the bubble's inset of 8; with text, the text's 12
    val headerInset = if (hasPictureHeader) 8.dp else 12.dp
    val hasHeader = showsName || style.showsThreadMark || inReplyTo != null
    val contentTop = when {
        !hasHeader -> if (reachesEdges) 0.dp else 8.dp
        inReplyTo == null && !style.showsThreadMark -> if (hasPictureHeader) 8.dp else 2.dp
        else -> 8.dp
    }
    val contentModifier = when {
        isBlocked -> Modifier.padding(top = contentTop, bottom = 8.dp)
        // Under a quote a post keeps the quote's inset at its sides (iOS `bubbleInsets`: 8 with reply details)
        postFit == SpiralPostFit.UnderQuote -> Modifier.padding(start = 8.dp, end = 8.dp, top = contentTop)
        // A post, a draft or a summary lays out its own insets
        reachesEdges || style.isInsetByContent || event.content is TimelineItemStickerContent -> Modifier.padding(top = contentTop)
        event.content is TimelineItemAttachmentsContent -> Modifier.padding(start = 8.dp, end = 8.dp, top = contentTop, bottom = 8.dp)
        else -> Modifier.padding(start = 12.dp, end = 12.dp, top = contentTop, bottom = 8.dp)
    }
    val isPinned = remember(timelineRoomInfo.pinnedEventIds, event.eventId) { event.eventId != null && event.eventId in timelineRoomInfo.pinnedEventIds }

    val name = @Composable {
        SpiralSenderName(
            event = event,
            isInBubble = true,
            onClick = onUserDataClick,
            onLongClick = onLongClick,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
        )
    }
    val threadMark = @Composable {
        SpiralThreadMark(modifier = Modifier.padding(start = headerInset, end = headerInset, top = if (showsName) 4.dp else 8.dp))
    }
    val quote = @Composable { details: InReplyToDetails ->
        SpiralQuote(
            inReplyTo = details,
            ink = ink,
            isInteractive = timelineMode !is Timeline.Mode.PinnedEvents,
            timelineProtectionState = timelineProtectionState,
            onClick = inReplyToClick,
            eventSink = eventSink,
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = if (showsName || style.showsThreadMark) 6.dp else 8.dp),
        )
    }
    val contentWithTime = @Composable {
        CompositionLocalProvider(LocalSpiralPostFit provides postFit) {
            SpiralContentWithTime(
                event = event,
                placement = style.time,
                isPinned = isPinned,
                eventSink = eventSink,
                contentModifier = contentModifier,
                eventContentView = eventContentView,
                modifier = Modifier.semantics(mergeDescendants = false) {
                    isTraversalGroup = true
                    traversalIndex = -1f
                },
            )
        }
    }
    if (inReplyTo != null) {
        // As upstream: the quote is as wide as the content, and the content as the quote
        EqualWidthColumn {
            if (showsName) name()
            if (style.showsThreadMark) threadMark()
            quote(inReplyTo)
            contentWithTime()
        }
    } else {
        Column {
            if (showsName) name()
            if (style.showsThreadMark) threadMark()
            contentWithTime()
        }
    }
}

/** The content, and the time where W3 § 6.2 puts it. Each placement calls the content once; a new placement (a font scale) makes it anew. */
@Suppress("ContentSlotReused")
@Composable
private fun SpiralContentWithTime(
    event: TimelineItem.Event,
    placement: TimePlacement,
    isPinned: Boolean,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    eventContentView: @Composable (Modifier, (ContentAvoidingLayoutData) -> Unit) -> Unit,
) {
    val sendInfo = @Composable { infoModifier: Modifier ->
        SpiralSendInfo(event = event, isPinned = isPinned, eventSink = eventSink, modifier = infoModifier)
    }
    when (placement) {
        TimePlacement.Capsule -> Box(modifier) {
            eventContentView(contentModifier) {}
            // The capsule has its own background, so it keeps the theme's colours
            sendInfo(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .background(ElementTheme.colors.bgSubtleSecondary, CircleShape)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        TimePlacement.Below -> Column(modifier) {
            eventContentView(contentModifier) {}
            sendInfo(
                Modifier
                    .align(Alignment.End)
                    .padding(start = 12.dp, end = 12.dp, top = 3.dp, bottom = 5.dp)
            )
        }
        TimePlacement.Hidden -> Box(modifier) { eventContentView(contentModifier) {} }
        TimePlacement.Aligned -> {
            val layoutDirection = LocalLayoutDirection.current
            // As upstream: a text written the other way lays out the other way, and the time keeps the screen's direction
            val content = event.content
            // A caption is a text too
            val text = (content as? TimelineItemTextContent)?.body ?: content.captionOrNull()
            val contentDirection = if (text != null) {
                remember(text, layoutDirection) {
                    when (TextDirection.detect(text)) {
                        TextDirection.Ltr, TextDirection.ContentOrLtr -> LayoutDirection.Ltr
                        TextDirection.Rtl, TextDirection.ContentOrRtl -> LayoutDirection.Rtl
                        else -> layoutDirection
                    }
                }
            } else {
                layoutDirection
            }
            // The time keeps the screen's direction; its wider side faces the text, whichever way the text runs
            val isMismatched = contentDirection != layoutDirection
            if (content is TimelineItemTextContent && content.hasAiNotice) {
                SpiralAiNoticeLayout(
                    contentDirection = contentDirection,
                    notice = { SpiralAiNoticeLine(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp)) },
                    time = { sendInfo(Modifier.padding(end = 12.dp, bottom = 4.dp)) },
                    modifier = modifier,
                ) {
                    CompositionLocalProvider(LocalLayoutDirection provides contentDirection) { eventContentView(contentModifier) {} }
                }
                return
            }
            CompositionLocalProvider(LocalLayoutDirection provides contentDirection) {
                ContentAvoidingLayout(
                    modifier = modifier,
                    // The content overlaps the empty space at the start of the time
                    spacing = (-4).dp,
                    overlayOffset = DpOffset(0.dp, (-1).dp),
                    shrinkContent = content is TimelineItemVoiceContent,
                    content = { eventContentView(contentModifier, this::onContentLayoutChange) },
                    overlay = {
                        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                            // The content reports its text's width without its own 12 of padding: 22 leaves the time 6 past the text
                            sendInfo(Modifier.padding(start = if (isMismatched) 12.dp else 22.dp, end = if (isMismatched) 22.dp else 12.dp, bottom = 4.dp))
                        }
                    },
                )
            }
        }
    }
}

/** "Thread" over a reply that belongs to one, shown alone in the room (W3 § 6.4). */
@Composable
private fun SpiralThreadMark(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = CompoundIcons.Threads(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = stringResource(CommonStrings.common_thread),
            style = ElementTheme.typography.fontBodyXsRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

/**
 * The quoted message: a translucent block with no outline, the name in the quoted sender's hue (white on blue). Its tap focuses the
 * quoted event, except in the pinned list (W3 § 6.3).
 */
@Composable
private fun SpiralQuote(
    inReplyTo: InReplyToDetails,
    ink: BubbleInk,
    isInteractive: Boolean,
    timelineProtectionState: TimelineProtectionState,
    onClick: () -> Unit,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(SpiralRadius.thumbnail)
    val validationState = rememberEventContentValidationState(eventId = inReplyTo.eventId(), eventContent = inReplyTo.content())
    val validation by validationState.collectOverallState()
    val latestEventSink by rememberUpdatedState(eventSink)
    LaunchedEffect(inReplyTo) {
        val mediaSources = inReplyTo.content()?.mediaSources() ?: return@LaunchedEffect
        latestEventSink(TimelineEvent.ValidateMedia(inReplyTo.eventId(), mediaSources, validationState))
    }
    val fill = when (ink) {
        // White on a white tint would read under 4.5:1: the blue darkens instead (iOS's quote on an own bubble)
        BubbleInk.Solid -> ElementTheme.colors.bgCanvasDefault
        BubbleInk.None, BubbleInk.Hollow -> ElementTheme.colors.textPrimary.copy(alpha = QUOTE_TINT)
    }
    val nameColor = if (ink == BubbleInk.Solid || inReplyTo !is InReplyToDetails.Ready) Color.Unspecified else senderColor(inReplyTo.senderId)
    Box(
        modifier = modifier
            .clip(shape)
            .then(
                when {
                    isTalkbackActive() -> Modifier.zIndex(1f)
                    !isInteractive || inReplyTo is InReplyToDetails.Error -> Modifier
                    else -> Modifier.clickable(onClick = onClick)
                }
            )
            .background(fill)
            .padding(4.dp)
    ) {
        ProvideCanvasColor(Color.Transparent) {
            InReplyToView(
                inReplyTo = inReplyTo,
                contentValidationValue = validation,
                hideImage = timelineProtectionState.hideMediaContent(inReplyTo.eventId()),
                senderNameColor = nameColor,
            )
        }
    }
}

private const val HOLLOW_FILL = 0.85f
private const val HOLLOW_OUTLINE = 0.45f
private const val QUOTE_TINT = 0.06f
