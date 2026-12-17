/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentValidationState
import io.element.android.libraries.mediaviewer.api.MediaInfo
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerState
import kotlinx.collections.immutable.ImmutableList

/**
 * Spiral's viewer (W10 § 6.1, A16 plan § 3.2): upstream's state untouched, and what Spiral adds for the page on screen.
 *
 * @param viewer upstream's state; its event sink takes everything but [SpiralMediaViewerEvent].
 * @param position "2 of 14", null on a loading or failed page.
 * @param controls which controls the page on screen offers.
 * @param thumbnails the strip, oldest first; empty when there is at most one media.
 * @param openedMediaSourceUrl the url of the media the viewer was opened on, with [MediaViewerState.initiallySelectedEventId] what
 *   names it (an album's pictures share their event); null when the viewer wasn't opened on one picture.
 * @param avatarHeading the screen's heading when the viewer shows an avatar, which has no title: only a screen reader hears it
 *   (A6; the operator, 2026-11-29). Null for the chat's media.
 * @param eventSink takes what Spiral adds; the rest goes to [MediaViewerState.eventSink].
 */
data class SpiralMediaViewerState(
    val viewer: MediaViewerState,
    val position: MediaViewerPosition?,
    val controls: MediaViewerControls,
    val thumbnails: ImmutableList<ViewerThumbnail>,
    val openedMediaSourceUrl: String?,
    val avatarHeading: AvatarHeading?,
    val eventSink: (SpiralMediaViewerEvent) -> Unit,
)

/**
 * What a screen reader hears as an avatar's heading: its person's or room's name, or "Avatar" when the name is empty or blank
 * (a room without a name, a profile whose name is ""), so the heading is never silent.
 */
@Immutable
sealed interface AvatarHeading {
    data class Named(val name: String) : AvatarHeading

    /** No name to say: the view says "Avatar" ([io.element.android.libraries.ui.strings.CommonStrings.a11y_avatar]). */
    data object Unnamed : AvatarHeading

    companion object {
        /**
         * The heading of a viewer on [listData]: null for the chat's media; for an avatar, whatever its page holds, the name its
         * one media carries (MediaViewerEntryPoint.createParamsForAvatar names it after its person or room).
         */
        fun of(isAvatar: Boolean, listData: List<MediaViewerPageData>): AvatarHeading? {
            if (!isAvatar) return null
            val name = listData.firstNotNullOfOrNull { (it as? MediaViewerPageData.MediaViewerData)?.mediaInfo?.filename }
            return name?.trim()?.takeIf { it.isNotEmpty() }?.let(::Named) ?: Unnamed
        }
    }
}

/**
 * One thumbnail of the strip.
 *
 * @param pagerKey the page it shows, as the pager keys it.
 * @param index that page's index in [MediaViewerState.listData].
 * @param source what to draw: the thumbnail, or a picture itself when it has none; null draws the kind's glyph.
 * @param mediaInfo the media's kind, for the glyph.
 * @param mediaSourceUrl the media's own url, which the content scanner judges with [source]'s.
 * @param validationState what the content scanner said; a refused media shows its glyph, never its picture.
 */
@Immutable
data class ViewerThumbnail(
    val pagerKey: Long,
    val index: Int,
    val source: MediaSource?,
    val mediaInfo: MediaInfo,
    val mediaSourceUrl: String,
    val validationState: ContentValidationState,
)

sealed interface SpiralMediaViewerEvent {
    /** Reply to [eventId], the page on screen, in the composer behind the viewer; the viewer has closed by then. */
    data class Reply(val eventId: EventId) : SpiralMediaViewerEvent
}
