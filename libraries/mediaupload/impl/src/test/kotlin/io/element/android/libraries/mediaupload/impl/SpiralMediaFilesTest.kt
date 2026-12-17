/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaupload.impl

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.media.FakeMediaUploadHandler
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfig
import io.element.android.libraries.mediaupload.api.allFiles
import io.element.android.libraries.mediaupload.api.deleteJob
import io.element.android.libraries.mediaupload.api.jobFolder
import io.element.android.libraries.mediaupload.api.readBytesAndDelete
import io.element.android.libraries.preferences.api.store.VideoCompressionPreset
import io.element.android.services.toolbox.test.sdk.FakeBuildVersionSdkIntProvider
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.hours

/**
 * Every send deletes exactly the files it made, by path, and nobody empties the pre-processor's shared folders: a send that ends, even
 * a failed one, leaves another send's files where they are. What is left behind goes once it is a day old.
 */
class SpiralMediaFilesTest : RobolectricTest() {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().context
    private val config = MediaOptimizationConfig(compressImages = false, videoCompressionPreset = VideoCompressionPreset.STANDARD)

    @Test
    fun `a single send or a voice message ending leaves an album's prepared files alone`() = runTest {
        val preProcessor = createPreProcessor()
        val timeline = FakeTimeline().apply {
            sendFileLambda = { _, _, _, _, _ -> Result.success(FakeMediaUploadHandler()) }
            sendVoiceMessageLambda = { _, _, _, _ -> Result.success(FakeMediaUploadHandler()) }
        }
        val album = DefaultMediaSender(preProcessor, FakeJoinedRoom(liveTimeline = timeline), Timeline.Mode.Live) { config }
        val prepared = album.preProcessMedia(copyOf(assetText).toUri(), MimeTypes.PlainText, config).getOrThrow()

        val other = DefaultMediaSender(preProcessor, FakeJoinedRoom(liveTimeline = timeline), Timeline.Mode.Live) { config }
        assertThat(other.sendMedia(copyOf(assetText).toUri(), MimeTypes.PlainText, null, null, null, config).isSuccess).isTrue()
        assertThat(other.sendVoiceMessage(copyOf(assetAudio).toUri(), assetAudio.mimeType, emptyList(), null).isSuccess).isTrue()

        assertThat(prepared.allFiles().all { it.exists() }).isTrue()
    }

    @Test
    fun `a single send that fails deletes its own prepared files and no other's`() = runTest {
        val preProcessor = createPreProcessor()
        var ownFile: File? = null
        val failing = FakeTimeline().apply {
            sendFileLambda = { file, _, _, _, _ ->
                ownFile = file
                Result.failure(IllegalStateException("no send queue"))
            }
        }
        val album = DefaultMediaSender(preProcessor, FakeJoinedRoom(liveTimeline = failing), Timeline.Mode.Live) { config }
        val prepared = album.preProcessMedia(copyOf(assetText).toUri(), MimeTypes.PlainText, config).getOrThrow()

        val other = DefaultMediaSender(preProcessor, FakeJoinedRoom(liveTimeline = failing), Timeline.Mode.Live) { config }
        assertThat(other.sendMedia(copyOf(assetText).toUri(), MimeTypes.PlainText, null, null, null, config).isFailure).isTrue()

        assertThat(ownFile!!.exists()).isFalse()
        assertThat(prepared.allFiles().all { it.exists() }).isTrue()
    }

    // Check of a fix: a job never deletes its caller's source, so a camera avatar can be tried again after a failed upload
    @Test
    fun `an avatar can be prepared again after its upload failed`() = runTest {
        val preProcessor = createPreProcessor()
        val photo = copyOf(assetImageJpeg, File(context.cacheDir, "photo.jpg"))
        val first = preProcessor.process(photo.toUri(), MimeTypes.Jpeg, deleteOriginal = false, config).getOrThrow()
        first.readBytesAndDelete()
        // The upload failed; Save is tapped again
        assertThat(photo.exists()).isTrue()
        val second = preProcessor.process(photo.toUri(), MimeTypes.Jpeg, deleteOriginal = false, config)
        assertThat(second.isSuccess).isTrue()
        assertThat(second.getOrThrow().file.name).isEqualTo("photo.jpg")
    }

    // Check of a fix: a send deletes its job when it ends, also after success
    @Test
    fun `a single send and a voice message delete their job once sent`() = runTest {
        val preProcessor = createPreProcessor()
        val uploaded = mutableListOf<File>()
        val timeline = FakeTimeline().apply {
            sendFileLambda = { file, _, _, _, _ -> Result.success(FakeMediaUploadHandler()).also { uploaded += file } }
            sendVoiceMessageLambda = { file, _, _, _ -> Result.success(FakeMediaUploadHandler()).also { uploaded += file } }
        }
        val sender = DefaultMediaSender(preProcessor, FakeJoinedRoom(liveTimeline = timeline), Timeline.Mode.Live) { config }
        val document = copyOf(assetText)
        assertThat(sender.sendMedia(document.toUri(), MimeTypes.PlainText, null, null, null, config).isSuccess).isTrue()
        assertThat(sender.sendVoiceMessage(copyOf(assetAudio).toUri(), assetAudio.mimeType, emptyList(), null).isSuccess).isTrue()

        assertThat(uploaded).hasSize(2)
        uploaded.forEach { file ->
            assertThat(file.exists()).isFalse()
            assertThat(file.parentFile!!.exists()).isFalse()
        }
        assertThat(document.exists()).isTrue()
    }

    // Check of a fix: two sends of the same name never share a path
    @Test
    fun `two sends of a photo with the same name keep their own files`() = runTest {
        val preProcessor = createPreProcessor()
        val a = copyOf(assetImageJpeg, File(context.cacheDir, "camera-a").apply { mkdirs() }.resolve("photo.jpg"))
        val b = copyOf(assetImageJpeg, File(context.cacheDir, "camera-b").apply { mkdirs() }.resolve("photo.jpg"))
        val first = preProcessor.process(a.toUri(), MimeTypes.Jpeg, deleteOriginal = false, config).getOrThrow()
        val second = preProcessor.process(b.toUri(), MimeTypes.Jpeg, deleteOriginal = false, config).getOrThrow()
        assertThat(first.file.name).isEqualTo("photo.jpg")
        assertThat(second.file.name).isEqualTo("photo.jpg")
        assertThat(first.file.path).isNotEqualTo(second.file.path)

        first.deleteJob()

        assertThat(first.file.exists()).isFalse()
        assertThat(second.allFiles().all { it.exists() }).isTrue()
    }

    @Test
    fun `the sweep removes a day-old job and keeps a fresh one`() = runTest {
        val preProcessor = createPreProcessor()
        val old = preProcessor.process(copyOf(assetText).toUri(), MimeTypes.PlainText, deleteOriginal = false, config).getOrThrow()
        val fresh = preProcessor.process(copyOf(assetText).toUri(), MimeTypes.PlainText, deleteOriginal = false, config).getOrThrow()
        val now = System.currentTimeMillis()
        val oldJob = old.jobFolder!!
        oldJob.setLastModified(now - 25.hours.inWholeMilliseconds)
        fresh.jobFolder!!.setLastModified(now - 1.hours.inWholeMilliseconds)

        assertThat(preProcessor.removeOrphans(now, 24.hours.inWholeMilliseconds)).isEqualTo(1)

        assertThat(oldJob.exists()).isFalse()
        assertThat(fresh.file.exists()).isTrue()
    }

    // Check of a fix: a job cancelled mid-way (a quality change, the editor, a dismissal) leaves no folder
    @Test
    fun `a job cancelled mid-transcode leaves no folder`() = runTest {
        val started = CompletableDeferred<File>()
        val stuck = object : VideoCompressor(context) {
            override fun compress(uri: Uri, videoCompressionPreset: VideoCompressionPreset, dir: File): Flow<VideoTranscodingEvent> = flow {
                started.complete(File(dir, "partial.mp4").apply { writeText("half") })
                awaitCancellation()
            }
        }
        val preProcessor = createPreProcessor(videoCompressor = stuck)
        val uploads = File(context.cacheDir, "uploads")
        val before = uploads.list().orEmpty().toSet()
        val job = launch { preProcessor.process(copyOf(assetVideo).toUri(), MimeTypes.Mp4, deleteOriginal = false, config) }
        val partial = started.await()
        assertThat(partial.exists()).isTrue()

        job.cancelAndJoin()

        assertThat(partial.parentFile!!.exists()).isFalse()
        assertThat(uploads.list().orEmpty().toSet() - before).isEmpty()
    }

    private fun copyOf(asset: Asset, to: File = File(context.cacheDir, "in-${UUID.randomUUID()}-${asset.filename}")): File = to.also { copy ->
        context.assets.open(asset.filename).use { input -> copy.outputStream().use { input.copyTo(it) } }
    }

    private fun TestScope.createPreProcessor(videoCompressor: VideoCompressor = VideoCompressor(context)) = AndroidMediaPreProcessor(
        context = context,
        thumbnailFactory = ThumbnailFactory(context, FakeBuildVersionSdkIntProvider(Build.VERSION_CODES.P)),
        imageCompressor = ImageCompressor(context, testCoroutineDispatchers()),
        videoCompressor = videoCompressor,
        coroutineDispatchers = testCoroutineDispatchers(),
        originalVideoReader = AndroidOriginalVideoReader(context),
    )
}
