/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import android.net.Uri
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.mediaviewer.api.MediaInfo
import io.element.android.libraries.mediaviewer.api.aPdfMediaInfo
import io.element.android.libraries.mediaviewer.api.aVideoMediaInfo
import io.element.android.libraries.mediaviewer.api.anAudioMediaInfo
import io.element.android.libraries.mediaviewer.api.anImageMediaInfo
import io.element.android.libraries.mediaviewer.api.local.LocalMedia
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.mediaviewer.impl.viewer.aMediaViewerPageData
import io.element.android.libraries.mediaviewer.impl.viewer.aMediaViewerState
import kotlinx.collections.immutable.persistentListOf

private const val SENDER = "Olena Kovalenko"
private const val DATE = "Today, 14:32"
private const val LONG_CAPTION = "Our first evening by the sea. The light lasted until almost ten, and we stayed on the pier " +
    "until the last ferry left. Next time we take the early train and walk the whole coast path to the lighthouse, " +
    "then dinner at the small place with the blue door that Taras keeps talking about."

private fun info(base: MediaInfo, senderName: String? = SENDER, caption: String? = null) =
    base.copy(senderName = senderName, dateSent = DATE, caption = caption, senderId = UserId("@olena:spiral.md"))

private fun page(
    info: MediaInfo,
    pagerKey: Long,
    downloaded: AsyncData<LocalMedia> = AsyncData.Success(LocalMedia(Uri.EMPTY, info)),
) = aMediaViewerPageData(
    downloadedMedia = downloaded,
    mediaInfo = info,
    eventId = EventId("\$event$pagerKey"),
    pagerKey = pagerKey,
)

/** A state as the presenter makes it: position, controls and strip computed from the pages. */
internal fun aSpiralMediaViewerState(
    pages: List<MediaViewerPageData>,
    currentIndex: Int = 0,
    isAvatar: Boolean = false,
    canReply: Boolean = true,
): SpiralMediaViewerState {
    val current = pages.getOrNull(currentIndex) as? MediaViewerPageData.MediaViewerData
    return SpiralMediaViewerState(
        viewer = aMediaViewerState(listData = pages, currentIndex = currentIndex, canShowInfo = !isAvatar),
        position = if (isAvatar) null else MediaViewerPosition.of(pages.map { it is MediaViewerPageData.MediaViewerData }, currentIndex),
        controls = current?.let {
            MediaViewerControls.of(
                isAvatar = isAvatar,
                hasEventId = it.eventId != null,
                isDownloaded = it.downloadedMedia.value.isSuccess(),
                canReply = canReply,
                senderIsMe = false,
                canRedactOwn = true,
                canRedactOther = false,
            )
        } ?: MediaViewerControls.NONE,
        thumbnails = if (isAvatar) persistentListOf() else pages.thumbnails(),
        openedMediaSourceUrl = null,
        avatarHeading = AvatarHeading.of(isAvatar, pages),
        eventSink = {},
    )
}

/** Fourteen pictures, the eighth oldest on screen, so the strip runs past both edges. */
internal fun aSpiralMediaViewerStateAlbumMiddle(): SpiralMediaViewerState {
    val pages = (13 downTo 0).map { key -> page(info(anImageMediaInfo()), pagerKey = key.toLong()) }
    return aSpiralMediaViewerState(pages, currentIndex = 6)
}

class SpiralMediaViewerStatePreviewParam : PreviewParameterProvider<SpiralMediaViewerState> {
    override val values: Sequence<SpiralMediaViewerState>
        get() = sequenceOf(
            // 0 A photo with a caption, alone: no strip.
            aSpiralMediaViewerState(listOf(page(info(anImageMediaInfo(), caption = "Sunset from the pier"), 0))),
            // 1 Fourteen, in the middle.
            aSpiralMediaViewerStateAlbumMiddle(),
            // 2 A video in an album of three.
            aSpiralMediaViewerState(
                listOf(
                    page(info(anImageMediaInfo()), 2),
                    page(info(aVideoMediaInfo(duration = "0:42")), 1),
                    page(info(anImageMediaInfo()), 0),
                ),
                currentIndex = 1,
            ),
            // 3 Audio.
            aSpiralMediaViewerState(listOf(page(info(anAudioMediaInfo(duration = "3:15")), 0))),
            // 4 A file (PDF), as upstream draws it in the pager.
            aSpiralMediaViewerState(listOf(page(info(aPdfMediaInfo()), 0))),
            // 5 Still downloading: share waits in its place.
            aSpiralMediaViewerState(listOf(page(info(anImageMediaInfo()), 1, AsyncData.Loading()), page(info(anImageMediaInfo()), 0)), 0),
            // 6 The download failed: Retry in the page, the chrome stays.
            aSpiralMediaViewerState(
                listOf(page(info(anImageMediaInfo()), 1, AsyncData.Failure(IllegalStateException("offline"))), page(info(anImageMediaInfo()), 0)),
                0,
            ),
            // 7 A loading page at the end of what is loaded.
            aSpiralMediaViewerState(
                listOf(MediaViewerPageData.Loading(Timeline.PaginationDirection.FORWARDS, 0L, pagerKey = -1L), page(info(anImageMediaInfo()), 0)),
                0
            ),
            // 8 A long caption scrolls within 96 dp.
            aSpiralMediaViewerState(listOf(page(info(anImageMediaInfo(), caption = LONG_CAPTION), 1), page(info(anImageMediaInfo()), 0))),
            // 9 No sender name: the id.
            aSpiralMediaViewerState(listOf(page(info(anImageMediaInfo(), senderName = null), 0))),
            // 10 No composer behind (the room's media): no Reply.
            aSpiralMediaViewerState(listOf(page(info(anImageMediaInfo()), 0)), canReply = false),
            // 11 An avatar: share and ⋯ (save) only; its name is a heading only a screen reader hears.
            aSpiralMediaViewerState(listOf(page(anImageMediaInfo(senderId = null).copy(filename = "Alice"), 0)), isAvatar = true),
            // 12 The chat's media couldn't be read: the error and Retry.
            aSpiralMediaViewerState(listOf(MediaViewerPageData.Failure(IllegalStateException("offline")))),
        )
}
