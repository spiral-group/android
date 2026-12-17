/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaupload.api

import io.element.android.libraries.androidutils.file.safeDelete
import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.GalleryItemInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.VideoInfo
import java.io.File

sealed interface MediaUploadInfo {
    val file: File

    data class Image(override val file: File, val imageInfo: ImageInfo, val thumbnailFile: File?) : MediaUploadInfo
    data class Video(override val file: File, val videoInfo: VideoInfo, val thumbnailFile: File?) : MediaUploadInfo
    data class Audio(override val file: File, val audioInfo: AudioInfo) : MediaUploadInfo
    data class VoiceMessage(override val file: File, val audioInfo: AudioInfo, val waveform: List<Float>) : MediaUploadInfo
    data class AnyFile(override val file: File, val fileInfo: FileInfo) : MediaUploadInfo
}

fun MediaUploadInfo.allFiles(): List<File> {
    return listOfNotNull(
        file,
        (this@allFiles as? MediaUploadInfo.Image)?.thumbnailFile,
        (this@allFiles as? MediaUploadInfo.Video)?.thumbnailFile,
    )
}

fun MediaUploadInfo.toGalleryItemInfo(): GalleryItemInfo {
    return when (this) {
        is MediaUploadInfo.Image -> GalleryItemInfo.Image(
            file = file,
            imageInfo = imageInfo,
            thumbnailFile = thumbnailFile,
        )
        is MediaUploadInfo.Video -> GalleryItemInfo.Video(
            file = file,
            videoInfo = videoInfo,
            thumbnailFile = thumbnailFile,
        )
        is MediaUploadInfo.Audio -> GalleryItemInfo.Audio(
            file = file,
            audioInfo = audioInfo,
        )
        is MediaUploadInfo.VoiceMessage -> GalleryItemInfo.Audio(
            file = file,
            audioInfo = audioInfo,
        )
        is MediaUploadInfo.AnyFile -> GalleryItemInfo.MediaFile(
            file = file,
            fileInfo = fileInfo,
        )
    }
}

// AGENT-PLATFORM: the pre-processor writes each job's outputs into its own folder, uploads/<job-uuid>/; null for an output made
// elsewhere (a test's). Its sender deletes it whole when the send ends.
val MediaUploadInfo.jobFolder: File?
    get() = file.parentFile?.takeIf { folder ->
        folder.parentFile?.name == UPLOADS_FOLDER && JOB_FOLDER_NAME.matches(folder.name)
    }

// AGENT-PLATFORM: deletes what this job made and nothing else: its files, and its folder when it has one
fun MediaUploadInfo.deleteJob() {
    allFiles().forEach { it.safeDelete() }
    jobFolder?.deleteRecursively()
}

// AGENT-PLATFORM: what was prepared to be read in one go (an avatar): its bytes, and its job deleted, whatever happens
fun MediaUploadInfo.readBytesAndDelete(): ByteArray = try {
    file.readBytes()
} finally {
    deleteJob()
}

private const val UPLOADS_FOLDER = "uploads"
private val JOB_FOLDER_NAME = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
