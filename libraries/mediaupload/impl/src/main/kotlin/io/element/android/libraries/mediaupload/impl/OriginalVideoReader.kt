/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaupload.impl

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.androidutils.media.runAndRelease
import io.element.android.libraries.core.data.tryOrNull
import io.element.android.libraries.di.annotations.ApplicationContext
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** What a video file says about itself; a value it doesn't say is null, never 0. */
data class OriginalVideoMetadata(
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val width: Long?,
    val height: Long?,
    val duration: Duration?,
)

/** Reads [OriginalVideoMetadata] of a file; null when the file can't be read as media at all (a damaged one). */
fun interface OriginalVideoReader {
    fun read(file: File): OriginalVideoMetadata?
}

@ContributesBinding(AppScope::class)
class AndroidOriginalVideoReader(
    @ApplicationContext private val context: Context,
) : OriginalVideoReader {
    override fun read(file: File): OriginalVideoMetadata? = tryOrNull {
        MediaMetadataRetriever().runAndRelease {
            setDataSource(context, Uri.fromFile(file))
            fun long(key: Int) = extractMetadata(key)?.toLongOrNull()?.takeIf { it > 0 }
            val rotation = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val rawWidth = long(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val rawHeight = long(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val isTurned = rotation == 90 || rotation == 270
            OriginalVideoMetadata(
                hasVideo = extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes",
                hasAudio = extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
                width = if (isTurned) rawHeight else rawWidth,
                height = if (isTurned) rawWidth else rawHeight,
                duration = long(MediaMetadataRetriever.METADATA_KEY_DURATION)?.milliseconds,
            )
        }
    }
}
