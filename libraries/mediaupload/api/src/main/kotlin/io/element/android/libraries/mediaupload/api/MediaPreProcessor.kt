/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaupload.api

import android.net.Uri

/**
 * Prepares a media file for upload: resizing, transcoding and stripping metadata that would leak information about the sender.
 */
interface MediaPreProcessor {
    /**
     * Given a [uri] and [mimeType], pre-processes the media before it's uploaded, resizing, transcoding, and removing sensitive info from its metadata.
     * If [deleteOriginal] is `true`, the file reference by the [uri] will be automatically deleted too when this process finishes.
     *
     * @param uri the media to process.
     * @param mimeType the MIME type of that media.
     * @param deleteOriginal whether to delete the source file once processing is done.
     * @param mediaOptimizationConfig how aggressively the media should be compressed.
     * @return a [Result] with the [MediaUploadInfo] containing all the info needed to begin the upload.
     */
    suspend fun process(
        uri: Uri,
        mimeType: String,
        deleteOriginal: Boolean,
        mediaOptimizationConfig: MediaOptimizationConfig,
    ): Result<MediaUploadInfo>

    /**
     * AGENT-PLATFORM: whoever sends deletes the files it got from [process], by path (MediaUploadInfo.allFiles); no caller empties the
     * pre-processor's shared folders, which may hold another send's files. What a process death leaves goes here, at a session's start.
     *
     * Deletes the files [process] made that are older than [maxAgeMillis] at [nowMillis]: those nobody is sending any more.
     * @return how many it deleted.
     */
    fun removeOrphans(nowMillis: Long, maxAgeMillis: Long): Int

    data class Failure(override val cause: Throwable?) : Exception(cause)
}
