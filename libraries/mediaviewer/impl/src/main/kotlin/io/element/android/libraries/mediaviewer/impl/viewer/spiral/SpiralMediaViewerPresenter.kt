/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeImage
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.MessageEventType
import io.element.android.libraries.matrix.api.room.powerlevels.permissionsAsState
import io.element.android.libraries.mediaviewer.api.MediaViewerEntryPoint
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * Wraps upstream's [io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPresenter] with what Spiral's viewer adds
 * (A16 plan § 3.1): the position, the controls of the page on screen with the room's permissions known before Info opens,
 * the thumbnail strip, and Reply.
 */
@AssistedInject
class SpiralMediaViewerPresenter(
    @Assisted private val viewerPresenter: Presenter<MediaViewerState>,
    @Assisted private val isAvatar: Boolean,
    @Assisted private val callback: MediaViewerEntryPoint.Callback,
    @Assisted private val openedMediaSource: MediaSource?,
    private val room: JoinedRoom,
) : Presenter<SpiralMediaViewerState> {
    @AssistedFactory
    fun interface Factory {
        fun create(
            viewerPresenter: Presenter<MediaViewerState>,
            isAvatar: Boolean,
            callback: MediaViewerEntryPoint.Callback,
            openedMediaSource: MediaSource?,
        ): SpiralMediaViewerPresenter
    }

    private data class Permissions(
        val canRedactOwn: Boolean,
        val canRedactOther: Boolean,
        val canSendMessage: Boolean,
    )

    @Composable
    override fun present(): SpiralMediaViewerState {
        val viewer = viewerPresenter.present()
        val permissions by room.permissionsAsState(Permissions(canRedactOwn = false, canRedactOther = false, canSendMessage = false)) { perms ->
            Permissions(
                canRedactOwn = perms.canOwnUserRedactOwn(),
                canRedactOther = perms.canOwnUserRedactOther(),
                canSendMessage = perms.canOwnUserSendMessage(MessageEventType.RoomMessage),
            )
        }
        val current = viewer.listData.getOrNull(viewer.currentIndex) as? MediaViewerPageData.MediaViewerData
        val controls = if (current == null) {
            MediaViewerControls.NONE
        } else {
            MediaViewerControls.of(
                isAvatar = isAvatar,
                hasEventId = current.eventId != null,
                isDownloaded = current.downloadedMedia.value.isSuccess(),
                // Read on every page shown, not kept: whether a composer is behind may change while the viewer is open.
                canReply = callback.canReply && permissions.canSendMessage,
                senderIsMe = current.mediaInfo.senderId?.let { it == room.sessionId },
                canRedactOwn = permissions.canRedactOwn,
                canRedactOther = permissions.canRedactOther,
            )
        }
        // An avatar isn't one of the chat's media: no "1 of 1".
        val position = if (isAvatar) null else MediaViewerPosition.of(viewer.listData.map { it is MediaViewerPageData.MediaViewerData }, viewer.currentIndex)

        fun handleEvent(event: SpiralMediaViewerEvent) {
            when (event) {
                is SpiralMediaViewerEvent.Reply -> if (callback.canReply && permissions.canSendMessage) callback.reply(event.eventId)
            }
        }

        return SpiralMediaViewerState(
            viewer = viewer,
            position = position,
            controls = controls,
            thumbnails = if (isAvatar) persistentListOf() else viewer.listData.thumbnails(),
            openedMediaSourceUrl = openedMediaSource?.safeUrl,
            avatarHeading = AvatarHeading.of(isAvatar, viewer.listData),
            eventSink = ::handleEvent,
        )
    }
}

/** The strip's thumbnails, oldest first; none when there is at most one media. */
internal fun List<MediaViewerPageData>.thumbnails() = mapIndexedNotNull { index, page ->
    (page as? MediaViewerPageData.MediaViewerData)?.let {
        val mimeType = it.mediaInfo.mimeType
        ViewerThumbnail(
            pagerKey = it.pagerKey,
            index = index,
            source = it.thumbnailSource ?: it.mediaSource.takeIf { mimeType.isMimeTypeImage() },
            mediaInfo = it.mediaInfo,
            mediaSourceUrl = it.mediaSource.safeUrl,
            validationState = it.validationState,
        )
    }
}
    .takeIf { it.size > 1 }
    .orEmpty()
    .reversed()
    .toImmutableList()
