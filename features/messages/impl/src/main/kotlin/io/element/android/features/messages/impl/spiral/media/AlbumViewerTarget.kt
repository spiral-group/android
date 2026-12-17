/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import io.element.android.features.messages.impl.MessagesFlowNode
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.mediaviewer.api.MediaInfo
import io.element.android.libraries.mediaviewer.api.MediaViewerEntryPoint

/**
 * The viewer for a tapped picture of an album that has been sent: the chat's own pager, opened at that picture, so the
 * person swipes on through the chat's media as from any picture (A16 plan § 3.5). The media timeline already gives each
 * picture of an album its own page; the viewer finds it by the event and the picture's source.
 *
 * Null for an album not sent yet (no event id), which keeps upstream's viewer of the album alone.
 */
internal fun albumItemViewerTarget(
    event: TimelineItem.Event,
    content: TimelineItemGalleryContent,
    itemIndex: Int,
    timelineMode: Timeline.Mode,
    canUseOverlay: Boolean,
    dateFormatter: DateFormatter,
): MessagesFlowNode.NavTarget.MediaViewer? {
    val eventId = event.eventId ?: return null
    val item = content.items.getOrNull(itemIndex) ?: return null
    val mode = if (item.type.isVisualMedia()) {
        MediaViewerEntryPoint.MediaViewerMode.TimelineImagesAndVideos(timelineMode)
    } else {
        MediaViewerEntryPoint.MediaViewerMode.TimelineFilesAndAudios(timelineMode)
    }
    return MessagesFlowNode.NavTarget.MediaViewer(
        mode = mode,
        eventId = eventId,
        mediaInfo = MediaInfo(
            filename = item.filename,
            caption = content.caption,
            htmlCaption = content.htmlCaption,
            mimeType = item.mimeType,
            // An album's pictures carry no size here; Info leaves the row out.
            fileSize = null,
            formattedFileSize = "",
            fileExtension = item.filename.substringAfterLast('.', missingDelimiterValue = ""),
            senderId = event.senderId,
            senderName = event.safeSenderName,
            senderAvatar = event.senderAvatar.url,
            dateSent = dateFormatter.format(event.sentTimeMillis, mode = DateFormatterMode.Day),
            dateSentFull = dateFormatter.format(timestamp = event.sentTimeMillis, mode = DateFormatterMode.Full),
            waveform = null,
            duration = null,
            sentTimeMillis = event.sentTimeMillis,
        ),
        mediaSource = item.mediaSource,
        thumbnailSource = item.thumbnailSource,
        canUseOverlay = canUseOverlay,
        blurHash = item.blurhash,
    )
}
