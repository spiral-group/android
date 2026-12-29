/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.attachments

import android.net.Uri
import androidx.compose.runtime.BroadcastFrameClock
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.Event
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.attachments.Attachment
import io.element.android.features.messages.impl.attachments.preview.AttachmentsPreviewEvent
import io.element.android.features.messages.impl.attachments.preview.AttachmentsPreviewPresenter
import io.element.android.features.messages.impl.attachments.preview.AttachmentsPreviewState
import io.element.android.features.messages.impl.attachments.preview.OnDoneListener
import io.element.android.features.messages.impl.attachments.preview.SendActionState
import io.element.android.features.messages.impl.attachments.preview.imageeditor.AttachmentImageEditor
import io.element.android.features.messages.impl.attachments.preview.imageeditor.AttachmentImageEdits
import io.element.android.features.messages.impl.attachments.preview.imageeditor.EditedLocalMedia
import io.element.android.features.messages.impl.attachments.video.MediaOptimizationSelectorState
import io.element.android.features.messages.impl.attachments.video.VideoCompressionPresetSelector
import io.element.android.features.messages.impl.fixtures.aMediaAttachment
import io.element.android.features.messages.test.attachments.video.FakeMediaOptimizationSelectorPresenterFactory
import io.element.android.libraries.androidutils.file.OutgoingFiles
import io.element.android.libraries.androidutils.file.TempDirectory
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_CAPTION
import io.element.android.libraries.matrix.test.media.FakeMediaUploadHandler
import io.element.android.libraries.matrix.test.permalink.FakeMentionLinkBuilder
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfig
import io.element.android.libraries.mediaupload.api.MediaPreProcessor
import io.element.android.libraries.mediaupload.api.MediaSender
import io.element.android.libraries.mediaupload.api.MediaSenderFactory
import io.element.android.libraries.mediaupload.api.MediaUploadInfo
import io.element.android.libraries.mediaupload.impl.DefaultMediaSender
import io.element.android.libraries.mediaupload.test.FakeMediaOptimizationConfigProvider
import io.element.android.libraries.mediaviewer.api.aPdfMediaInfo
import io.element.android.libraries.mediaviewer.api.anImageMediaInfo
import io.element.android.libraries.mediaviewer.api.local.LocalMedia
import io.element.android.libraries.mediaviewer.test.viewer.aLocalMedia
import io.element.android.libraries.preferences.api.store.VideoCompressionPreset
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.fake.FakeTemporaryUriDeleter
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/** What goes out when several things were picked together (W3 § 8.2, A15 § 9.2), and that nothing goes out twice. */
class SpiralAlbumSendTest : RobolectricTest() {
    @get:Rule
    val warmUpRule = WarmUpRule()

    /** One send to the timeline: what it carried. */
    private data class Sent(val kind: String, val files: List<String>, val caption: String?, val inReplyTo: EventId?)

    private val sent = mutableListOf<Sent>()

    /** The picked media's sources the preview deleted (a camera's temporary copies). */
    private val deletedSources = mutableListOf<String>()

    /**
     * The outgoing files' root, under which each preview has its own directory, for the tests that check them; null for the others,
     * whose prepared files are only names.
     */
    private var uploads: File? = null

    /** Whether a picture can be edited; the edited picture is written into the preview's directory, as the app's editor does. */
    private var canEdit = false

    /** The names of the files left under [uploads], each once. */
    private fun uploadedNames(): List<String> = uploads!!.walkTopDown().filter { it.isFile }.map { it.name }.distinct().sorted().toList()

    /** When set, each single send waits for it. */
    private var sendGate: CompletableDeferred<Unit>? = null

    /** When set, each single send waits for its own turn. */
    private var sendTurns: Channel<Unit>? = null
    private val failingFiles = mutableSetOf<String>()

    private val timeline = FakeTimeline().apply {
        sendImageLambda = { file, _, _, caption, _, inReplyTo -> recordFiles("image", listOf(file), caption, inReplyTo) }
        sendFileLambda = { file, _, caption, _, inReplyTo -> recordFiles("file", listOf(file), caption, inReplyTo) }
        sendGalleryLambda = { items, caption, _, inReplyTo -> recordFiles("album", items.map { it.file }, caption, inReplyTo) }
    }

    private fun recordFiles(kind: String, files: List<File>, caption: String?, inReplyTo: EventId?): Result<FakeMediaUploadHandler> {
        // A prepared file that was deleted under the send can't go
        if (uploads != null && files.any { !it.exists() }) return Result.failure(IllegalStateException("the prepared file is gone"))
        return record(kind, files.map { it.name }, caption, inReplyTo)
    }

    private fun record(kind: String, files: List<String>, caption: String?, inReplyTo: EventId?): Result<FakeMediaUploadHandler> {
        if (files.any { it in failingFiles }) return Result.failure(IllegalStateException("send failed"))
        sent += Sent(kind, files, caption, inReplyTo)
        return Result.success(FakeMediaUploadHandler())
    }

    private fun Attachment.name() = (this as Attachment.Media).localMedia.uri.lastPathSegment

    private fun pictures(count: Int) = (1..count).map { "p$it.jpg" }

    @Test
    fun `one picture goes alone with the caption and reply`() = runTest {
        sendAndWait(pictures(1))
        assertThat(sent).containsExactly(Sent("image", listOf("p1.jpg"), A_CAPTION, AN_EVENT_ID))
        // Once it went, its temporary source goes too: the pre-processor leaves its callers' sources alone
        assertThat(deletedSources).containsExactly("file:///tmp/p1.jpg")
    }

    @Test
    fun `two to ten pictures go as one album with the caption and reply`() = runTest {
        for (count in listOf(2, 4, 10)) {
            sent.clear()
            sendAndWait(pictures(count))
            assertThat(sent).containsExactly(Sent("album", pictures(count), A_CAPTION, AN_EVENT_ID))
        }
    }

    @Test
    fun `eleven pictures from the document picker go one by one, the caption and reply on the first`() = runTest {
        sendAndWait(pictures(11))
        assertThat(sent.map { it.kind }).containsExactlyElementsIn(List(11) { "image" })
        assertThat(sent.flatMap { it.files }).containsExactlyElementsIn(pictures(11)).inOrder()
        assertThat(sent.first().caption).isEqualTo(A_CAPTION)
        assertThat(sent.first().inReplyTo).isEqualTo(AN_EVENT_ID)
        assertThat(sent.drop(1).map { it.caption to it.inReplyTo }.distinct()).containsExactly(null to null)
    }

    @Test
    fun `a file among pictures sends each one by one, the caption on the first only`() = runTest {
        sendAndWait(listOf("p1.jpg", "doc.pdf", "p2.jpg"))
        assertThat(sent).containsExactly(
            Sent("image", listOf("p1.jpg"), A_CAPTION, AN_EVENT_ID),
            Sent("file", listOf("doc.pdf"), null, null),
            Sent("image", listOf("p2.jpg"), null, null),
        ).inOrder()
    }

    @Test
    fun `a failed item stops nothing, and a retry sends only it, without the caption already sent`() = runTest {
        // Nothing's source goes before everything went: the retry needs it
        deletedSources.clear()
        failingFiles += "doc.pdf"
        val presenter = createAttachmentsPreviewPresenter(listOf("p1.jpg", "doc.pdf", "p2.jpg"))
        presenter.test {
            val initial = awaitItem()
            initial.textEditorState.setMarkdown(A_CAPTION)
            initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            assertThat(sent.flatMap { it.files }).containsExactly("p1.jpg", "p2.jpg").inOrder()
            assertThat((failed.sendActionState as SendActionState.Failure).mediaInfos.map { it.file.name }).containsExactly("doc.pdf")

            failingFiles.clear()
            sent.clear()
            assertThat(deletedSources).isEmpty()
            failed.eventSink(AttachmentsPreviewEvent.SendAttachment)
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
            assertThat(sent).containsExactly(Sent("file", listOf("doc.pdf"), null, null))
        }
    }

    // Once an item has gone, it leaves the preview and can never be sent again, whatever the person does afterwards
    @Test
    fun `what went leaves the preview, and a retry after dismissing the dialog sends only the rest`() = runTest {
        failingFiles += "d2.pdf"
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "d2.pdf")).test {
            val initial = awaitItem()
            initial.textEditorState.setMarkdown(A_CAPTION)
            initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            assertThat(failed.attachments.map { it.name() }).containsExactly("d2.pdf")
            failed.eventSink(AttachmentsPreviewEvent.CancelAndClearSendState)
            failingFiles.clear()
            sent.clear()
            val dismissed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            dismissed.eventSink(AttachmentsPreviewEvent.SendAttachment)
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
            assertThat(sent).containsExactly(Sent("file", listOf("d2.pdf"), null, null))
        }
    }

    @Test
    fun `an edit after a partial send prepares and sends only what is left`() = runTest {
        failingFiles += "p3.jpg"
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "p3.jpg")).test {
            val initial = awaitItem()
            initial.textEditorState.setMarkdown(A_CAPTION)
            initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            failed.eventSink(AttachmentsPreviewEvent.CancelAndClearSendState)
            // An edit of what is shown, which prepares the media again
            val dismissed = consumeItemsUntilPredicate { it.sendActionState !is SendActionState.Failure }.last()
            dismissed.eventSink(AttachmentsPreviewEvent.OpenImageEditor)
            val editing = consumeItemsUntilPredicate { it.imageEditorState != null }.last()
            editing.eventSink(AttachmentsPreviewEvent.ApplyImageEdits)
            val prepared = consumeItemsUntilPredicate { it.imageEditorState == null && it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            assertThat(prepared.attachments.map { it.name() }).containsExactly("p3.jpg")
            failingFiles.clear()
            sent.clear()
            prepared.eventSink(AttachmentsPreviewEvent.SendAttachment)
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
            assertThat(sent).containsExactly(Sent("image", listOf("p3.jpg"), null, null))
        }
    }

    @Test
    fun `when the first item fails, the caption and the reply go with it on the retry`() = runTest {
        failingFiles += "p1.jpg"
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "d2.pdf")).test {
            val initial = awaitItem()
            initial.textEditorState.setMarkdown(A_CAPTION)
            initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            assertThat(sent).containsExactly(Sent("file", listOf("d1.pdf"), null, null), Sent("file", listOf("d2.pdf"), null, null)).inOrder()
            assertThat(failed.attachments.map { it.name() }).containsExactly("p1.jpg")
            failingFiles.clear()
            sent.clear()
            failed.eventSink(AttachmentsPreviewEvent.SendAttachment)
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
            assertThat(sent).containsExactly(Sent("image", listOf("p1.jpg"), A_CAPTION, AN_EVENT_ID))
        }
    }

    // Review follow-up: the prepared files of what didn't go stay for the retry, and go once everything went or the preview closes
    @Test
    fun `after a partial failure the retry's prepared files still exist, and go once all went`() = runTest {
        uploads = createTempDirectory("uploads").toFile()
        failingFiles += "d2.pdf"
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "d2.pdf")).test {
            val initial = awaitItem()
            initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            advanceUntilIdle()
            assertThat(uploadedNames()).contains("d2.pdf")
            failingFiles.clear()
            failed.eventSink(AttachmentsPreviewEvent.SendAttachment)
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
            advanceUntilIdle()
            assertThat(sent.map { it.files.single() }).containsExactly("p1.jpg", "d1.pdf", "d2.pdf").inOrder()
            assertThat(uploadedNames()).isEmpty()
        }
    }

    // Scoped check: files go only after the send has ended. Closing mid-send lets it finish with its files, then deletes them
    @Test
    fun `closing the preview mid-send lets the send finish with its files, then deletes them`() = runTest {
        uploads = createTempDirectory("uploads").toFile()
        canEdit = true
        val gate = CompletableDeferred<Unit>()
        sendGate = gate
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "d2.pdf")).test {
            editShownPicture(awaitItem())
            val ready = consumeItemsUntilPredicate { it.imageEditorState == null && it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            ready.eventSink(AttachmentsPreviewEvent.SendAttachment)
            advanceUntilIdle()
            ready.eventSink(AttachmentsPreviewEvent.CancelAndDismiss)
            advanceUntilIdle()
            // Still on its way: nothing of it is gone
            assertThat(uploadedNames()).containsExactly("d1.pdf", "d2.pdf", "p1-edited.jpg")
            gate.complete(Unit)
            advanceUntilIdle()
            assertThat(sent.map { it.files.single() }).containsExactly("p1-edited.jpg", "d1.pdf", "d2.pdf").inOrder()
            assertThat(uploadedNames()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Scoped check: the preview going away some other way mid-send (navigation, the room closed) does the same, also when an item
    // then fails: nobody is left to retry it, so its files go
    @Test
    fun `a preview destroyed mid-send lets the send end, then deletes its files even when an item failed`() = runTest {
        uploads = createTempDirectory("uploads").toFile()
        canEdit = true
        failingFiles += "p1-edited.jpg"
        val gate = CompletableDeferred<Unit>()
        sendGate = gate
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf")).test {
            editShownPicture(awaitItem())
            val ready = consumeItemsUntilPredicate { it.imageEditorState == null && it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            ready.eventSink(AttachmentsPreviewEvent.SendAttachment)
            advanceUntilIdle()
            // The composition ends here, as when the node is destroyed
            cancelAndIgnoreRemainingEvents()
        }
        advanceUntilIdle()
        assertThat(uploadedNames()).contains("p1-edited.jpg")
        gate.complete(Unit)
        advanceUntilIdle()
        assertThat(sent.map { it.files.single() }).containsExactly("d1.pdf")
        assertThat(uploadedNames()).isEmpty()
    }

    // Scoped check: what a failed send kept for its retry, prepared and edited, goes with the preview, without relying on the
    // pre-processor's sweep of its folder
    @Test
    fun `closing the preview after a partial failure deletes what was prepared and edited`() = runTest {
        uploads = createTempDirectory("uploads").toFile()
        canEdit = true
        failingFiles += "p2-edited.jpg"
        // The edited picture is the first, shown, and stays at its place: only the cleanup is tested here
        createAttachmentsPreviewPresenter(listOf("p2.jpg", "d1.pdf", "p1.jpg")).test {
            editShownPicture(awaitItem())
            val ready = consumeItemsUntilPredicate { it.imageEditorState == null && it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            ready.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            advanceUntilIdle()
            assertThat(uploadedNames()).contains("p2-edited.jpg")
            failed.eventSink(AttachmentsPreviewEvent.CancelAndDismiss)
            advanceUntilIdle()
            assertThat(uploadedNames()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Scoped check: a preview deletes only its own files, so another preview's send ending can't take them
    @Test
    fun `one preview's send ending doesn't delete another preview's files`() = runTest {
        uploads = createTempDirectory("uploads").toFile()
        val gate = CompletableDeferred<Unit>()
        sendGate = gate
        createAttachmentsPreviewPresenter(listOf("a1.jpg")).test {
            val readyA = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            readyA.eventSink(AttachmentsPreviewEvent.SendAttachment)
            advanceUntilIdle()
            // Meanwhile another preview prepares its own media in the same folder
            createAttachmentsPreviewPresenter(listOf("b1.jpg")).test {
                consumeItemsUntilPredicate { it.sendActionState is SendActionState.Sending.ReadyToUpload }
                assertThat(uploadedNames()).containsExactly("a1.jpg", "b1.jpg")
                gate.complete(Unit)
                advanceUntilIdle()
                assertThat(sent.map { it.files.single() }).containsExactly("a1.jpg")
                assertThat(uploadedNames()).containsExactly("b1.jpg")
                cancelAndIgnoreRemainingEvents()
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Scoped checks: as items go one by one, the item shown stays shown, and the screen never reads past the shorter list
    @Test
    fun `the item shown stays shown when one before it goes`() = runTest {
        val turns = Channel<Unit>(Channel.UNLIMITED)
        sendTurns = turns
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "d2.pdf")).test {
            awaitItem().eventSink(AttachmentsPreviewEvent.SetCurrentCarouselIndex(1))
            val ready = consumeItemsUntilPredicate { it.currentIndex == 1 && it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            ready.eventSink(AttachmentsPreviewEvent.SendAttachment)
            turns.send(Unit)
            val afterFirst = consumeItemsUntilPredicate { it.attachments.size == 2 }.last()
            assertThat(afterFirst.attachments[afterFirst.currentIndex].name()).isEqualTo("d1.pdf")
            turns.send(Unit)
            turns.send(Unit)
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
        }
    }

    @Test
    fun `the last item shown stays in range when the ones before it go`() = runTest {
        failingFiles += "d2.pdf"
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "d2.pdf")).test {
            awaitItem().eventSink(AttachmentsPreviewEvent.SetCurrentCarouselIndex(2))
            val ready = consumeItemsUntilPredicate { it.currentIndex == 2 && it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            ready.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            advanceUntilIdle()
            val shown = latest(failed)
            assertThat(shown.attachments.map { it.name() }).containsExactly("d2.pdf")
            assertThat(shown.currentIndex).isEqualTo(0)
        }
    }

    // Scoped check: the carousel swiped while items go changes nothing of the send
    @Test
    fun `swiping the carousel while items go sends every one`() = runTest {
        val turns = Channel<Unit>(Channel.UNLIMITED)
        sendTurns = turns
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "d2.pdf")).test {
            val ready = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            ready.eventSink(AttachmentsPreviewEvent.SendAttachment)
            repeat(3) { turn ->
                ready.eventSink(AttachmentsPreviewEvent.SetCurrentCarouselIndex(turn % 2))
                turns.send(Unit)
                advanceUntilIdle()
            }
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
            assertThat(sent.map { it.files.single() }).containsExactly("p1.jpg", "d1.pdf", "d2.pdf").inOrder()
        }
    }

    // Check of a fix: the preview left by navigation deletes the temporary copies of what was picked, after any send
    @Test
    fun `a preview left by navigation deletes the picked temporary copies`() = runTest {
        createAttachmentsPreviewPresenter(listOf("photo.jpg")).test {
            consumeItemsUntilPredicate { it.sendActionState is SendActionState.Sending.ReadyToUpload }
            // The composition ends here, as when the node goes
            cancelAndIgnoreRemainingEvents()
        }
        advanceUntilIdle()
        assertThat(deletedSources).containsExactly("file:///tmp/photo.jpg")
    }

    @Test
    fun `a preview left by navigation mid-send deletes the picked copies once the send ended`() = runTest {
        val gate = CompletableDeferred<Unit>()
        sendGate = gate
        createAttachmentsPreviewPresenter(listOf("photo.jpg")).test {
            val ready = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
            ready.eventSink(AttachmentsPreviewEvent.SendAttachment)
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }
        advanceUntilIdle()
        assertThat(deletedSources).isEmpty()
        gate.complete(Unit)
        advanceUntilIdle()
        assertThat(deletedSources).contains("file:///tmp/photo.jpg")
    }

    /** Rotates the picture shown and applies it, which writes an edited file and prepares it again. */
    private suspend fun ReceiveTurbine<AttachmentsPreviewState>.editShownPicture(state: AttachmentsPreviewState) {
        state.eventSink(AttachmentsPreviewEvent.OpenImageEditor)
        val editing = consumeItemsUntilPredicate { it.imageEditorState != null }.last()
        editing.eventSink(AttachmentsPreviewEvent.RotateImageToTheLeft)
        consumeItemsUntilPredicate { it.imageEditorState?.edits?.hasChanges == true }.last()
            .eventSink(AttachmentsPreviewEvent.ApplyImageEdits)
    }

    // Review follow-up: what is left being prepared again must not replace the failure the person is shown. The screen recomposes only on
    // a frame here, after the send has ended, as it can on a device.
    @Test
    fun `the failure stays on screen when items after the failed one went`() = runTest {
        failingFiles += "p1.jpg"
        val clock = BroadcastFrameClock()
        val presenter = createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf", "d2.pdf"))
        withContext(clock) {
            moleculeFlow(RecompositionMode.ContextClock) { presenter.present() }.test {
                fun frame() {
                    clock.sendFrame(0L)
                    advanceUntilIdle()
                }
                advanceUntilIdle()
                repeat(3) { frame() }
                val ready = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Sending.ReadyToUpload }.last()
                ready.eventSink(AttachmentsPreviewEvent.SendAttachment)
                // The whole send, with no frame: d1 and d2 go, p1 fails
                advanceUntilIdle()
                repeat(5) { frame() }
                assertThat(sent.map { it.files.single() }).containsExactly("d1.pdf", "d2.pdf").inOrder()
                assertThat(latest(ready).sendActionState).isInstanceOf(SendActionState.Failure::class.java)
            }
        }
    }

    // Review follow-up: the edit button follows the item shown, not its place
    @Test
    fun `when a picture went and a PDF is shown in its place, there is no edit button`() = runTest {
        failingFiles += "d1.pdf"
        createAttachmentsPreviewPresenter(listOf("p1.jpg", "d1.pdf")).test {
            val initial = consumeItemsUntilPredicate { it.canEditImage }.last()
            initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            advanceUntilIdle()
            val shown = latest(failed)
            assertThat(shown.attachments.map { it.name() }).containsExactly("d1.pdf")
            assertThat(shown.canEditImage).isFalse()
        }
    }

    @Test
    fun `a failed album keeps everything, and a retry sends the album once with its caption`() = runTest {
        failingFiles += "p2.jpg"
        val presenter = createAttachmentsPreviewPresenter(pictures(3))
        presenter.test {
            val initial = awaitItem()
            initial.textEditorState.setMarkdown(A_CAPTION)
            initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
            val failed = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Failure }.last()
            assertThat(sent).isEmpty()
            failingFiles.clear()
            failed.eventSink(AttachmentsPreviewEvent.SendAttachment)
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
            assertThat(sent).containsExactly(Sent("album", pictures(3), A_CAPTION, AN_EVENT_ID))
        }
    }

    @Test
    fun `two taps on send send one message`() = runTest {
        for (files in listOf(pictures(1), pictures(4))) {
            sent.clear()
            val presenter = createAttachmentsPreviewPresenter(files)
            presenter.test {
                val initial = awaitItem()
                initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
                initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
                val uploading = consumeItemsUntilPredicate { it.sendActionState is SendActionState.Sending.Uploading }.last()
                uploading.eventSink(AttachmentsPreviewEvent.SendAttachment)
                val done = consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }.last()
                done.eventSink(AttachmentsPreviewEvent.SendAttachment)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(sent).hasSize(1)
        }
    }

    /** The last state, once everything has settled: the one given when nothing came after it. */
    private suspend fun <T> ReceiveTurbine<T>.latest(seen: T): T =
        cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<T>>().lastOrNull()?.value ?: seen

    private suspend fun TestScope.sendAndWait(files: List<String>) {
        val presenter = createAttachmentsPreviewPresenter(files)
        presenter.test {
            val initial = awaitItem()
            initial.textEditorState.setMarkdown(A_CAPTION)
            initial.eventSink(AttachmentsPreviewEvent.SendAttachment)
            consumeItemsUntilPredicate { it.sendActionState == SendActionState.Done }
        }
    }

    private fun TestScope.createAttachmentsPreviewPresenter(files: List<String>, onDone: () -> Unit = {}): AttachmentsPreviewPresenter {
        val room = FakeJoinedRoom(liveTimeline = timeline)
        val outgoingFiles = OutgoingFiles(uploads ?: createTempDirectory("outgoing").toFile())
        return AttachmentsPreviewPresenter(
            attachments = files.map {
                aMediaAttachment(aLocalMedia(uri = Uri.parse("file:///tmp/$it"), mediaInfo = if (it.endsWith(".jpg")) anImageMediaInfo() else aPdfMediaInfo()))
            }.toImmutableList(),
            onDoneListener = OnDoneListener { onDone() },
            mediaSenderFactory = MediaSenderFactory { timelineMode ->
                val sender = DefaultMediaSender(
                    preProcessor = ByNamePreProcessor(writesFiles = uploads != null),
                    room = room,
                    timelineMode = timelineMode,
                    outgoingFiles = outgoingFiles,
                    mediaOptimizationConfigProvider = {
                        MediaOptimizationConfig(compressImages = true, videoCompressionPreset = VideoCompressionPreset.STANDARD)
                    },
                )
                GatedMediaSender(sender) {
                    sendGate?.await()
                    sendTurns?.receive()
                }
            },
            mentionLinkBuilder = FakeMentionLinkBuilder(),
            outgoingFiles = outgoingFiles,
            temporaryUriDeleter = FakeTemporaryUriDeleter { uri -> deletedSources += uri.toString() },
            attachmentImageEditor = if (canEdit) FileWritingEditor else NoImageEditor,
            sessionCoroutineScope = this,
            dispatchers = testCoroutineDispatchers(),
            mediaOptimizationSelectorPresenterFactory = FakeMediaOptimizationSelectorPresenterFactory(
                fakePresenter = {
                    MediaOptimizationSelectorState(
                        index = 0,
                        maxUploadSize = AsyncData.Uninitialized,
                        videoSizeEstimations = AsyncData.Uninitialized,
                        isImageOptimizationEnabled = null,
                        selectedVideoPreset = null,
                        displayMediaSelectorViews = false,
                        displayVideoPresetSelectorDialog = false,
                        eventSink = {},
                    )
                }
            ),
            videoCompressionPresetSelector = VideoCompressionPresetSelector(),
            timelineMode = Timeline.Mode.Live,
            inReplyToEventId = AN_EVENT_ID,
            mediaOptimizationConfigProvider = FakeMediaOptimizationConfigProvider(),
        )
    }

    /**
     * A `.jpg` is prepared as a picture, anything else as a file. With [writesFiles], each is a real file in the directory the preview
     * gives, as the app's pre-processor writes there.
     */
    private class ByNamePreProcessor(private val writesFiles: Boolean) : MediaPreProcessor {
        override suspend fun process(
            uri: Uri,
            mimeType: String,
            into: TempDirectory,
            mediaOptimizationConfig: MediaOptimizationConfig,
        ): Result<MediaUploadInfo> {
            val name = uri.lastPathSegment!!
            val file = if (writesFiles) into.newFileNamed(name).apply { writeText(name) } else File(name)
            return Result.success(
                if (file.name.endsWith(".jpg")) {
                    MediaUploadInfo.Image(file, ImageInfo(100, 100, MimeTypes.Jpeg, 1000, null, null, null), thumbnailFile = null)
                } else {
                    MediaUploadInfo.AnyFile(file, FileInfo(MimeTypes.Pdf, 1000, null, null))
                }
            )
        }
    }

    /** Writes the edited picture as `<name>-edited.jpg` into the directory the preview gives, as the app's editor does. */
    private object FileWritingEditor : AttachmentImageEditor {
        override suspend fun canEdit(localMedia: LocalMedia) = true
        override suspend fun exportEdits(localMedia: LocalMedia, edits: AttachmentImageEdits, into: TempDirectory): Result<EditedLocalMedia> {
            val name = localMedia.uri.lastPathSegment!!.removeSuffix(".jpg") + "-edited.jpg"
            val file = into.newFileNamed(name).apply { writeText(name) }
            return Result.success(EditedLocalMedia(localMedia.copy(uri = Uri.parse("file:///tmp/$name")), file))
        }
    }

    /** A sender whose single sends wait for [before]. */
    private class GatedMediaSender(private val delegate: MediaSender, private val before: suspend () -> Unit) : MediaSender by delegate {
        override suspend fun sendPreProcessedMedia(
            mediaUploadInfo: MediaUploadInfo,
            caption: String?,
            formattedCaption: String?,
            inReplyToEventId: EventId?,
        ): Result<Unit> {
            before()
            return delegate.sendPreProcessedMedia(mediaUploadInfo, caption, formattedCaption, inReplyToEventId)
        }
    }

    private object NoImageEditor : AttachmentImageEditor {
        override suspend fun canEdit(localMedia: LocalMedia) = false
        override suspend fun exportEdits(localMedia: LocalMedia, edits: AttachmentImageEdits, into: TempDirectory): Result<EditedLocalMedia> =
            Result.failure(IllegalStateException("no editing here"))
    }
}
