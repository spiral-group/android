/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import io.element.android.compound.theme.BubbleInk
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAttachmentsContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAudioContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemFileContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLocationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStickerContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVideoContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContent
import io.element.android.libraries.matrix.api.timeline.Timeline

/**
 * How a message's bubble is drawn, from its content alone (W3 § 6.1, § 6.2; iOS `TimelineItemBubbledStylerView`). Nothing here depends on
 * the screen, so a row's style is the same on every pass.
 */
internal data class SpiralBubbleStyle(
    /** A fill or an outline round the content; a photo, a video, a map or an album alone has none, a sticker never. */
    val hasSurface: Boolean,
    /** A picture, a post or a draft touches the bubble's edges, and what sits with it keeps the inset. */
    val pictureReachesEdges: Boolean,
    val ink: BubbleInk,
    val time: TimePlacement,
    /** The thread mark above the content: a reply in a thread, shown in the room. */
    val showsThreadMark: Boolean,
    /** A post, a draft or a call summary lays its own insets out; the bubble adds none. */
    val isInsetByContent: Boolean = false,
    /** The board's corner with the sender's small one (AD39), or a card's 24 all round (W3 § 6.1). */
    val isCard: Boolean = false,
) {
    /**
     * Media the content scanner refused: a card in a bubble on its sender's side, blue with white on it when mine (W3 § 6.1; iOS
     * `ownBubbleInk` with a content scanning failure); its time is beside its text.
     */
    fun blocked(isMine: Boolean): SpiralBubbleStyle =
        copy(hasSurface = true, pictureReachesEdges = false, ink = if (isMine) BubbleInk.Solid else BubbleInk.None, time = TimePlacement.Aligned)
}

/** Where the time and its marks go (W3 § 6.2). */
internal enum class TimePlacement {
    /** Over the text's last line, which leaves it room. */
    Aligned,

    /** A capsule over the picture, 6 from its corner. */
    Capsule,

    /** A line under the content, at its end. */
    Below,

    /** None: a live location being shared. */
    Hidden,
}

/**
 * @param timelineMode a thread's own timeline shows no thread mark.
 * @param isLargeText a font scale of 1.5 and more puts a file's time under it.
 * @param isSharingLocationNow an own live location still being shared, which shows no time.
 */
internal fun TimelineItem.Event.bubbleStyle(timelineMode: Timeline.Mode, isLargeText: Boolean, isSharingLocationNow: Boolean): SpiralBubbleStyle {
    val showsThreadMark = timelineMode !is Timeline.Mode.Thread && threadInfo is TimelineItemThreadInfo.ThreadResponse
    val hasHeader = inReplyTo != null || showsThreadMark
    val content = content
    val hasSurface = when (content) {
        is TimelineItemImageContent -> hasHeader || content.showCaption
        is TimelineItemVideoContent -> hasHeader || content.showCaption
        is TimelineItemGalleryContent -> hasHeader || content.showCaption
        is TimelineItemLocationContent -> hasHeader
        is TimelineItemStickerContent -> false
        else -> true
    }
    val pictureReachesEdges = when (content) {
        is TimelineItemImageContent, is TimelineItemVideoContent, is TimelineItemGalleryContent, is TimelineItemLocationContent -> true
        // Edge to edge, the bubble's shape rounding it, with no frame of the bubble's colour round it (iOS `bubbleInsets`: zero)
        is SpiralPostContent, is SpiralDraftContent -> true
        else -> false
    }
    val ink = when {
        !isMine || !hasSurface -> BubbleInk.None
        isHollowBubble() -> BubbleInk.Hollow
        else -> BubbleInk.Solid
    }
    val time = when (content) {
        is TimelineItemImageContent -> if (content.showCaption) TimePlacement.Aligned else TimePlacement.Capsule
        is TimelineItemVideoContent -> if (content.showCaption) TimePlacement.Aligned else TimePlacement.Capsule
        is TimelineItemGalleryContent -> if (content.showCaption) TimePlacement.Aligned else TimePlacement.Capsule
        is TimelineItemAttachmentsContent -> if (content.showCaption) TimePlacement.Aligned else TimePlacement.Below
        is TimelineItemStickerContent -> TimePlacement.Capsule
        is TimelineItemLocationContent -> if (isSharingLocationNow) TimePlacement.Hidden else TimePlacement.Capsule
        is TimelineItemPollContent -> TimePlacement.Below
        // A strip under a post or a draft, never over it; a row under the call summary (W3 § 6.2)
        is SpiralPostContent, is SpiralDraftContent, is SpiralCallSummaryContent -> TimePlacement.Below
        // Beside the content, and under it at large text sizes
        is TimelineItemFileContent, is TimelineItemAudioContent, is TimelineItemVoiceContent, is TimelineItemEncryptedContent ->
            if (isLargeText) TimePlacement.Below else TimePlacement.Aligned
        else -> TimePlacement.Aligned
    }
    return SpiralBubbleStyle(
        hasSurface = hasSurface,
        pictureReachesEdges = pictureReachesEdges,
        ink = ink,
        time = time,
        showsThreadMark = showsThreadMark,
        isInsetByContent = content is SpiralPostContent || content is SpiralDraftContent || content is SpiralCallSummaryContent,
        isCard = content is SpiralCallSummaryContent,
    )
}

/** An own message that can't be shown is drawn by its outline, so it doesn't weigh what a real one does. */
internal fun TimelineItem.Event.isHollowBubble(): Boolean = when (content) {
    is TimelineItemRedactedContent, is TimelineItemEncryptedContent, is TimelineItemUnknownContent -> true
    else -> false
}
