/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaupload.impl

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.androidutils.file.createTmpFile
import io.element.android.libraries.androidutils.file.getFileName
import io.element.android.libraries.androidutils.file.safeRenameTo
import io.element.android.libraries.androidutils.hash.hash
import io.element.android.libraries.androidutils.media.runAndRelease
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.data.tryOrNull
import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.core.mimetype.MimeTypes.ensureDefaultSubtype
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeAudio
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeImage
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeVideo
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfig
import io.element.android.libraries.mediaupload.api.MediaPreProcessor
import io.element.android.libraries.mediaupload.api.MediaUploadInfo
import io.element.android.libraries.preferences.api.store.VideoCompressionPreset
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

// AGENT-PLATFORM: no TemporaryUriDeleter: a job never deletes its caller's source; each job writes into its own folder (see process)
@ContributesBinding(AppScope::class)
class AndroidMediaPreProcessor(
    @ApplicationContext private val context: Context,
    private val thumbnailFactory: ThumbnailFactory,
    private val imageCompressor: ImageCompressor,
    private val videoCompressor: VideoCompressor,
    private val coroutineDispatchers: CoroutineDispatchers,
    private val originalVideoReader: OriginalVideoReader, // AGENT-PLATFORM: the original's own metadata when its transcode fails
) : MediaPreProcessor {
    companion object {
        /**
         * Used for calculating `inSampleSize` for bitmaps.
         *
         * *Note*: Ideally, this should result in images of up to (but not included) 2560x2560 being sent. However, images with very different width and height
         * values may surpass this limit. (i.e.: an image of `480x3000px` would have `inSampleSize=1` and be sent as is).
         */
        private const val IMAGE_SCALE_REF_SIZE = 1280

        private val notCompressibleImageTypes = listOf(MimeTypes.Gif, MimeTypes.WebP)

        // AGENT-PLATFORM: what both apps' players take (iOS's AVPlayer has no WebM or Matroska)
        private val videoTypesEveryoneCanPlay = setOf(MimeTypes.Mp4, "video/quicktime", "video/x-m4v")

        // AGENT-PLATFORM: an MP4 with sound and no picture
        private const val AUDIO_MP4 = "audio/mp4"
    }

    private val contentResolver = context.contentResolver

    private val cacheDir = context.cacheDir
    private val baseTmpFileDir = File(cacheDir, "uploads")

    // AGENT-PLATFORM: every output of this job goes into its own folder, uploads/<job>/, which its sender deletes whole when the send
    // ends; nothing here deletes a file it didn't make, so the caller's source (a camera's photo.jpg) stays for a retry. A job that didn't
    // end with its result leaves nothing: failed, or cancelled (a quality change, the editor, a dismissal mid-transcode), which
    // runCatchingExceptions rethrows, hence the finally.
    override suspend fun process(
        uri: Uri,
        mimeType: String,
        deleteOriginal: Boolean,
        mediaOptimizationConfig: MediaOptimizationConfig,
    ): Result<MediaUploadInfo> {
        val jobDir = File(baseTmpFileDir, UUID.randomUUID().toString())
        var isDone = false
        try {
            return processInJob(uri, mimeType, deleteOriginal, mediaOptimizationConfig, jobDir).also { isDone = it.isSuccess }
        } finally {
            if (!isDone) jobDir.deleteRecursively()
        }
    }

    // AGENT-PLATFORM: upstream's process(), in the job's folder
    private suspend fun processInJob(
        uri: Uri,
        mimeType: String,
        deleteOriginal: Boolean,
        mediaOptimizationConfig: MediaOptimizationConfig,
        jobDir: File,
    ): Result<MediaUploadInfo> = withContext(coroutineDispatchers.computation) {
        runCatchingExceptions {
            jobDir.mkdirs()
            val resolvedMimeType = mimeType.ensureDefaultSubtype()
            val result = when {
                resolvedMimeType == MimeTypes.Svg -> processSvgImage(uri, resolvedMimeType, jobDir) // AGENT-PLATFORM: jobDir
                resolvedMimeType.isMimeTypeImage() -> {
                    val imageMimeType = resolveImageMimeType(uri, mimeType).ensureDefaultSubtype()
                    val shouldBeCompressed = mediaOptimizationConfig.compressImages && imageMimeType !in notCompressibleImageTypes
                    processImage(uri, imageMimeType, shouldBeCompressed, jobDir) // AGENT-PLATFORM: jobDir
                }
                // AGENT-PLATFORM: each with the job's folder
                resolvedMimeType.isMimeTypeVideo() -> processVideo(uri, resolvedMimeType, mediaOptimizationConfig.videoCompressionPreset, jobDir)
                resolvedMimeType.isMimeTypeAudio() -> processAudio(uri, resolvedMimeType, jobDir)
                else -> processFile(uri, resolvedMimeType, jobDir)
            }
            // AGENT-PLATFORM: only what the caller asked to be deleted (a voice recording); a temporary URI stays its caller's
            if (deleteOriginal) {
                tryOrNull {
                    Timber.w("Deleting original uri $uri")
                    contentResolver.delete(uri, null, null)
                }
            }
            result.postProcess(uri, jobDir)
        }
    }.mapFailure { MediaPreProcessor.Failure(it) }

    // AGENT-PLATFORM: by age, at a session's start, instead of emptying the folders under a send in progress: the jobs (and any loose
    // file of an older version) in the uploads folder that a process death left behind
    override fun removeOrphans(nowMillis: Long, maxAgeMillis: Long): Int = baseTmpFileDir.listFiles().orEmpty()
        .filter { nowMillis - it.lastModified() > maxAgeMillis }
        .count { it.deleteRecursively() }

    private suspend fun processFile(uri: Uri, mimeType: String, jobDir: File): MediaUploadInfo { // AGENT-PLATFORM: jobDir
        Timber.d("Processing file ${uri.path.orEmpty().hash()}")
        val file = copyToTmpFile(uri, jobDir)
        val info = FileInfo(
            mimetype = mimeType,
            size = file.length(),
            thumbnailInfo = null,
            thumbnailSource = null,
        )
        return MediaUploadInfo.AnyFile(file, info)
    }

    // AGENT-PLATFORM: jobDir
    private fun MediaUploadInfo.postProcess(uri: Uri, jobDir: File): MediaUploadInfo {
        Timber.d("Finished processing, post-processing ${uri.path.orEmpty().hash()}")
        val name = context.getFileName(uri) ?: return this
        // AGENT-PLATFORM: the display name, inside the job's own folder: two sends of "photo.jpg" never share a path, and the source's
        // own path is never the output's
        val renamedFile = File(jobDir, name).also {
            file.safeRenameTo(it)
        }
        return when (this) {
            is MediaUploadInfo.AnyFile -> copy(file = renamedFile)
            is MediaUploadInfo.Audio -> copy(file = renamedFile)
            is MediaUploadInfo.Image -> copy(file = renamedFile)
            is MediaUploadInfo.Video -> copy(file = renamedFile)
            is MediaUploadInfo.VoiceMessage -> copy(file = renamedFile)
        }
    }

    /**
     * The declared mime type can be broader than the image actually is - a wildcard from a share intent, or a mislabelled file - and the encoder is picked
     * from it. Re-encoding a transparent image as JPEG flattens its alpha channel to black, so resolve the real format from the image header first.
     */
    private fun resolveImageMimeType(uri: Uri, declaredMimeType: String): String {
        if (declaredMimeType == MimeTypes.Png || declaredMimeType == MimeTypes.Jpeg) return declaredMimeType
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        tryOrNull {
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }
        return options.outMimeType ?: declaredMimeType
    }

    private suspend fun processImage(uri: Uri, mimeType: String, shouldBeCompressed: Boolean, jobDir: File): MediaUploadInfo { // AGENT-PLATFORM: jobDir
        Timber.d("Processing image ${uri.path.orEmpty().hash()}")

        suspend fun processImageWithCompression(): MediaUploadInfo {
            // Read the orientation metadata from its own stream. Trying to reuse this stream for compression will fail.
            val orientation = contentResolver.openInputStream(uri).use { input ->
                val exifInterface = input?.let { ExifInterface(it) }
                exifInterface?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
            } ?: ExifInterface.ORIENTATION_UNDEFINED

            val compressionResult = imageCompressor.compressToTmpFile(
                inputStreamProvider = { contentResolver.openInputStream(uri)!! },
                resizeMode = ResizeMode.Approximate(IMAGE_SCALE_REF_SIZE, IMAGE_SCALE_REF_SIZE),
                mimeType = mimeType,
                orientation = orientation,
                dir = jobDir, // AGENT-PLATFORM
            ).getOrThrow()
            val thumbnailResult = thumbnailFactory.createImageThumbnail(
                file = compressionResult.file,
                mimeType = mimeType,
                dir = jobDir, // AGENT-PLATFORM
            )
            val imageInfo = compressionResult.toImageInfo(
                mimeType = mimeType,
                thumbnailResult = thumbnailResult
            )
            removeSensitiveImageMetadata(compressionResult.file)
            return MediaUploadInfo.Image(
                file = compressionResult.file,
                imageInfo = imageInfo,
                thumbnailFile = thumbnailResult?.file
            )
        }

        suspend fun processImageWithoutCompression(): MediaUploadInfo {
            val file = copyToTmpFile(uri, jobDir) // AGENT-PLATFORM: in the job's folder
            val thumbnailResult = thumbnailFactory.createImageThumbnail(
                file = file,
                mimeType = mimeType,
                dir = jobDir, // AGENT-PLATFORM
            )
            val (width, height) = extractOrientedImageDimensions(file)
            val imageInfo = ImageInfo(
                width = width,
                height = height,
                mimetype = mimeType,
                size = file.length(),
                thumbnailInfo = thumbnailResult?.info,
                thumbnailSource = null,
                blurhash = thumbnailResult?.blurhash,
            )
            removeSensitiveImageMetadata(file)
            return MediaUploadInfo.Image(
                file = file,
                imageInfo = imageInfo,
                thumbnailFile = thumbnailResult?.file
            )
        }

        return if (shouldBeCompressed) {
            processImageWithCompression()
        } else {
            processImageWithoutCompression()
        }
    }

    private val svgDimensionExtractor = SvgDimensionExtractor()

    private suspend fun processSvgImage(uri: Uri, mimeType: String, jobDir: File): MediaUploadInfo { // AGENT-PLATFORM: jobDir
        Timber.d("Processing SVG image ${uri.path.orEmpty().hash()}")
        val file = copyToTmpFile(uri, jobDir)
        val size = svgDimensionExtractor.extractDimensions(file)
        val imageInfo = ImageInfo(
            width = size.width.toLong(),
            height = size.height.toLong(),
            mimetype = mimeType,
            size = file.length(),
            thumbnailInfo = null,
            thumbnailSource = null,
            blurhash = null,
        )
        return MediaUploadInfo.Image(
            file = file,
            imageInfo = imageInfo,
            thumbnailFile = null,
        )
    }

    // AGENT-PLATFORM: jobDir
    private suspend fun processVideo(uri: Uri, mimeType: String?, videoCompressionPreset: VideoCompressionPreset, jobDir: File): MediaUploadInfo {
        Timber.d("Processing video ${uri.path.orEmpty().hash()}")
        val resultFile = runCatchingExceptions {
            videoCompressor.compress(uri, videoCompressionPreset, jobDir) // AGENT-PLATFORM: jobDir
                .onEach {
                    if (it is VideoTranscodingEvent.Progress) {
                        Timber.d("Video compression progress: ${it.value}%")
                    } else if (it is VideoTranscodingEvent.Completed) {
                        Timber.d("Video compression completed: ${it.file.path}")
                    }
                }
                .filterIsInstance<VideoTranscodingEvent.Completed>()
                .first()
                .file
        }
            .onFailure {
                Timber.e(it, "Failed to compress video: $uri")
            }
            .getOrNull()

        if (resultFile != null) {
            val thumbnailInfo = thumbnailFactory.createVideoThumbnail(resultFile, jobDir) // AGENT-PLATFORM: jobDir
            val videoInfo = extractVideoMetadata(resultFile, mimeType, thumbnailInfo)
            return MediaUploadInfo.Video(
                file = resultFile,
                videoInfo = videoInfo,
                thumbnailFile = thumbnailInfo?.file
            )
        } else {
            Timber.d("Could not transcode video ${uri.path.orEmpty().hash()}, sending original file as plain file")
            // AGENT-PLATFORM: a video the receivers can play goes as one, untouched; only what can't be read stays a typeless file
            // (ANDROID-PLAN «A video whose transcode fails goes out as a typeless file»)
            processOriginalVideo(uri, mimeType, jobDir)?.let { return it }
            // If the video could not be compressed, just use the original one, but send it as a file
            return processFile(uri, MimeTypes.OctetStream, jobDir)
        }
    }

    // AGENT-PLATFORM: the original as `m.video` with its own type, size, length and dimensions (absent when unknown, never 0); an MP4
    // with sound and no picture as audio; null when the type is one some receivers can't play, the file has neither picture nor sound, or
    // it can't be read (a damaged one)
    private suspend fun processOriginalVideo(uri: Uri, mimeType: String?, jobDir: File): MediaUploadInfo? {
        if (mimeType !in videoTypesEveryoneCanPlay) return null
        val file = copyToTmpFile(uri, jobDir)
        val metadata = originalVideoReader.read(file)
        if (metadata == null) {
            Timber.w("Could not read the original video ${uri.path.orEmpty().hash()} either")
            file.delete()
            return null
        }
        if (!metadata.hasVideo) { // AGENT-PLATFORM: sound only is audio
            file.delete()
            // Sound and no picture is audio; neither is nothing anyone can play
            return if (metadata.hasAudio) processAudio(uri, AUDIO_MP4, jobDir) else null
        }
        val thumbnail = tryOrNull { thumbnailFactory.createVideoThumbnail(file, jobDir) }
        val videoInfo = VideoInfo(
            duration = metadata.duration,
            width = metadata.width,
            height = metadata.height,
            mimetype = mimeType,
            size = file.length(),
            thumbnailInfo = thumbnail?.info,
            // Will be computed by the rust sdk
            thumbnailSource = null,
            blurhash = thumbnail?.blurhash,
        )
        return MediaUploadInfo.Video(file = file, videoInfo = videoInfo, thumbnailFile = thumbnail?.file)
    }

    private suspend fun processAudio(uri: Uri, mimeType: String?, jobDir: File): MediaUploadInfo { // AGENT-PLATFORM: jobDir
        Timber.d("Processing audio ${uri.path.orEmpty().hash()}")
        val file = copyToTmpFile(uri, jobDir)
        return MediaMetadataRetriever().runAndRelease {
            setDataSource(context, Uri.fromFile(file))
            val info = AudioInfo(
                duration = extractDuration(),
                size = file.length(),
                mimetype = mimeType,
            )

            MediaUploadInfo.Audio(file, info)
        }
    }

    private fun removeSensitiveImageMetadata(file: File) {
        // Remove GPS info, user comments and subject location tags
        ExifInterface(file).apply {
            // See ExifInterface.TAG_GPS_INFO_IFD_POINTER
            setAttribute("GPSInfoIFDPointer", null)
            setAttribute(ExifInterface.TAG_USER_COMMENT, null)
            setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, null)

            setAttribute(ExifInterface.TAG_GPS_VERSION_ID, null)
            setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, null)
            setAttribute(ExifInterface.TAG_GPS_ALTITUDE, null)
            setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, null)
            setAttribute(ExifInterface.TAG_GPS_DATESTAMP, null)
            setAttribute(ExifInterface.TAG_GPS_SATELLITES, null)
            setAttribute(ExifInterface.TAG_GPS_STATUS, null)
            setAttribute(ExifInterface.TAG_GPS_MEASURE_MODE, null)
            setAttribute(ExifInterface.TAG_GPS_DOP, null)
            setAttribute(ExifInterface.TAG_GPS_SPEED_REF, null)
            setAttribute(ExifInterface.TAG_GPS_SPEED, null)
            setAttribute(ExifInterface.TAG_GPS_TRACK_REF, null)
            setAttribute(ExifInterface.TAG_GPS_TRACK, null)
            setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION_REF, null)
            setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION, null)
            setAttribute(ExifInterface.TAG_GPS_MAP_DATUM, null)
            setAttribute(ExifInterface.TAG_GPS_DEST_BEARING_REF, null)
            setAttribute(ExifInterface.TAG_GPS_DEST_BEARING, null)
            setAttribute(ExifInterface.TAG_GPS_DEST_DISTANCE_REF, null)
            setAttribute(ExifInterface.TAG_GPS_DEST_DISTANCE, null)
            setAttribute(ExifInterface.TAG_GPS_PROCESSING_METHOD, null)
            setAttribute(ExifInterface.TAG_GPS_AREA_INFORMATION, null)
            setAttribute(ExifInterface.TAG_GPS_DIFFERENTIAL, null)
            setAttribute(ExifInterface.TAG_GPS_H_POSITIONING_ERROR, null)
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, null)
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, null)
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, null)
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, null)
            setAttribute(ExifInterface.TAG_GPS_DEST_LONGITUDE, null)
            setAttribute(ExifInterface.TAG_GPS_DEST_LONGITUDE_REF, null)
            tryOrNull { saveAttributes() }
        }
    }

    private suspend fun createTmpFileWithInput(inputStream: InputStream, jobDir: File): File? { // AGENT-PLATFORM: jobDir
        return withContext(coroutineDispatchers.io) {
            tryOrNull {
                // AGENT-PLATFORM: in the job's own folder
                if (!jobDir.exists()) {
                    jobDir.mkdirs()
                }
                val tmpFile = context.createTmpFile(jobDir)
                tmpFile.outputStream().use { inputStream.copyTo(it) }
                tmpFile
            }
        }
    }

    private fun extractVideoMetadata(file: File, mimeType: String?, thumbnailResult: ThumbnailResult?): VideoInfo =
        MediaMetadataRetriever().runAndRelease {
            setDataSource(context, Uri.fromFile(file))

            val rotation = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0
            val rawWidth = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toLong() ?: 0L
            val rawHeight = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toLong() ?: 0L

            val (width, height) = if (rotation == 90 || rotation == 270) rawHeight to rawWidth else rawWidth to rawHeight

            VideoInfo(
                duration = extractDuration(),
                width = width,
                height = height,
                mimetype = mimeType,
                size = file.length(),
                thumbnailInfo = thumbnailResult?.info,
                // Will be computed by the rust sdk
                thumbnailSource = null,
                blurhash = thumbnailResult?.blurhash,
            )
        }

    private suspend fun copyToTmpFile(uri: Uri, jobDir: File): File { // AGENT-PLATFORM: jobDir
        return contentResolver.openInputStream(uri)?.use { createTmpFileWithInput(it, jobDir) }
            ?: error("Could not copy the contents of $uri to a temporary file")
    }

    private fun extractOrientedImageDimensions(file: File): Pair<Long, Long> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)

        val rawWidth = options.outWidth.toLong()
        val rawHeight = options.outHeight.toLong()
        val orientation = tryOrNull {
            ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        } ?: ExifInterface.ORIENTATION_UNDEFINED

        return orientedImageDimensions(
            rawWidth = rawWidth,
            rawHeight = rawHeight,
            orientation = orientation,
        )
    }
}

private fun ImageCompressionResult.toImageInfo(mimeType: String, thumbnailResult: ThumbnailResult?) = ImageInfo(
    width = width.toLong(),
    height = height.toLong(),
    mimetype = mimeType,
    size = size,
    thumbnailInfo = thumbnailResult?.info,
    // Will be computed by the rust sdk
    thumbnailSource = null,
    blurhash = thumbnailResult?.blurhash,
)

private fun MediaMetadataRetriever.extractDuration(): Duration {
    val durationInMs = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
    return durationInMs.milliseconds
}

internal fun orientedImageDimensions(rawWidth: Long, rawHeight: Long, orientation: Int): Pair<Long, Long> {
    return if (orientation.rotatesRightAngle()) {
        rawHeight to rawWidth
    } else {
        rawWidth to rawHeight
    }
}

private fun Int.rotatesRightAngle(): Boolean {
    return this == ExifInterface.ORIENTATION_ROTATE_90 ||
        this == ExifInterface.ORIENTATION_ROTATE_270 ||
        this == ExifInterface.ORIENTATION_TRANSPOSE ||
        this == ExifInterface.ORIENTATION_TRANSVERSE
}
