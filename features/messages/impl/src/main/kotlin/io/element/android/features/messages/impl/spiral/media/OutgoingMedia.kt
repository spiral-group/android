/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.mediaupload.api.MediaSender
import io.element.android.libraries.mediaupload.api.MediaUploadInfo
import io.element.android.libraries.spiral.timeline.AlbumSplit
import kotlinx.coroutines.Job
import timber.log.Timber
import kotlin.coroutines.cancellation.CancellationException

/**
 * What was picked together, on its way out (W3 § 8.2, A15 § 9.2): one album when [AlbumSplit] says so, else one by one with the caption and
 * the reply on the first. A failed item stops nothing. It remembers what a retry needs: whether the caption and the reply already went, and
 * that a send begun one by one goes on one by one, never regrouped into an album.
 */
internal class OutgoingMedia(private val mediaSender: MediaSender) {
    /** The send under way; while it runs, another tap sends nothing. */
    var job: Job? = null
    val isSending: Boolean get() = job?.isActive == true

    private var isCaptionSent = false
    private var isOneByOne = false

    data class Failure(val error: Throwable, val unsent: List<MediaUploadInfo>)

    /** Sends [items]; null when all went, else the first error and what didn't go. [onSent] gets each item that went. */
    suspend fun send(
        items: List<MediaUploadInfo>,
        caption: String?,
        inReplyToEventId: EventId?,
        onSent: suspend (MediaUploadInfo) -> Unit,
    ): Failure? {
        val plan = if (isOneByOne) {
            items.indices.map { AlbumSplit.Send.Single(it, isFirst = it == 0) }
        } else {
            AlbumSplit.plan(items.map { it.albumKind() })
        }
        isOneByOne = plan.any { it is AlbumSplit.Send.Single }
        val unsent = mutableListOf<MediaUploadInfo>()
        var firstError: Throwable? = null
        for (send in plan) {
            val group = when (send) {
                is AlbumSplit.Send.Album -> send.items.map { items[it] }
                is AlbumSplit.Send.Single -> listOf(items[send.item])
            }
            val carriesCaption = !isCaptionSent && (send !is AlbumSplit.Send.Single || send.isFirst)
            val result = runCatchingExceptions {
                val itemCaption = caption.takeIf { carriesCaption }
                val itemReply = inReplyToEventId.takeIf { carriesCaption }
                when (send) {
                    is AlbumSplit.Send.Album -> mediaSender.sendGallery(group, itemCaption, null, itemReply)
                    is AlbumSplit.Send.Single -> mediaSender.sendPreProcessedMedia(group.single(), itemCaption, null, itemReply)
                }.getOrThrow()
            }
            val error = result.exceptionOrNull()
            if (error == null) {
                if (carriesCaption) isCaptionSent = true
                // What follows a send that went can't undo it, nor stop the rest
                group.forEach { sent ->
                    runCatchingExceptions { onSent(sent) }.onFailure { Timber.e(it, "After an attachment went") }
                }
            } else {
                if (error is CancellationException) throw error
                Timber.e(error, "Failed to send ${group.size} attachment(s)")
                firstError = firstError ?: error
                unsent += group
            }
        }
        return firstError?.let { Failure(it, unsent) }
    }
}

/** What [AlbumSplit] groups by. */
private fun MediaUploadInfo.albumKind() = when (this) {
    is MediaUploadInfo.Image -> AlbumSplit.MediaKind.Photo
    is MediaUploadInfo.Video -> AlbumSplit.MediaKind.Video
    is MediaUploadInfo.Audio,
    is MediaUploadInfo.VoiceMessage,
    is MediaUploadInfo.AnyFile -> AlbumSplit.MediaKind.Other
}
