/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.attachments.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.messages.impl.attachments.Attachment
import io.element.android.features.messages.impl.attachments.preview.imageeditor.AttachmentImageEditor
import io.element.android.features.messages.impl.attachments.preview.imageeditor.AttachmentImageEditorState
import io.element.android.features.messages.impl.attachments.preview.imageeditor.AttachmentImageEdits
import io.element.android.features.messages.impl.attachments.video.MediaOptimizationSelectorPresenter
import io.element.android.features.messages.impl.attachments.video.MediaOptimizationSelectorState
import io.element.android.features.messages.impl.attachments.video.VideoCompressionPresetSelector
import io.element.android.features.messages.impl.spiral.media.OutgoingMedia
import io.element.android.libraries.androidutils.file.OutgoingFiles
import io.element.android.libraries.androidutils.file.TempDirectory
import io.element.android.libraries.androidutils.file.TemporaryUriDeleter
import io.element.android.libraries.androidutils.file.safeDelete
import io.element.android.libraries.androidutils.hash.hash
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.coroutine.firstInstanceOf
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeVideo
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.permalink.MentionLinkBuilder
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfig
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfigProvider
import io.element.android.libraries.mediaupload.api.MediaSenderFactory
import io.element.android.libraries.mediaupload.api.MediaUploadInfo
import io.element.android.libraries.preferences.api.store.VideoCompressionPreset
import io.element.android.libraries.textcomposer.model.TextEditorState
import io.element.android.libraries.textcomposer.model.rememberMarkdownTextEditorState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@AssistedInject
class AttachmentsPreviewPresenter(
    @Assisted private val attachments: ImmutableList<Attachment>,
    @Assisted private val onDoneListener: OnDoneListener,
    @Assisted timelineMode: Timeline.Mode,
    @Assisted private val inReplyToEventId: EventId?,
    mediaSenderFactory: MediaSenderFactory,
    private val mentionLinkBuilder: MentionLinkBuilder,
    private val outgoingFiles: OutgoingFiles,
    private val temporaryUriDeleter: TemporaryUriDeleter,
    private val attachmentImageEditor: AttachmentImageEditor,
    private val mediaOptimizationSelectorPresenterFactory: MediaOptimizationSelectorPresenter.Factory,
    private val videoCompressionPresetSelector: VideoCompressionPresetSelector,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
    private val mediaOptimizationConfigProvider: MediaOptimizationConfigProvider,
) : Presenter<AttachmentsPreviewState> {
    @AssistedFactory
    interface Factory {
        fun create(
            attachments: ImmutableList<Attachment>,
            timelineMode: Timeline.Mode,
            onDoneListener: OnDoneListener,
            inReplyToEventId: EventId?,
        ): AttachmentsPreviewPresenter
    }

    data class AttachmentAndEdits(
        val attachment: Attachment,
        val edits: AttachmentImageEdits,
        // AGENT-PLATFORM: its place in what was picked, and what was picked, so that the preview can drop what went (W3 § 8.2)
        val index: Int = 0,
        val original: Attachment = attachment,
    )

    private val mediaSender = mediaSenderFactory.create(timelineMode)

    private val outgoing = OutgoingMedia(mediaSender) // AGENT-PLATFORM: what was picked together, on its way out (W3 § 8.2)

    private val arePickedCopiesDeleted = AtomicBoolean(false) // AGENT-PLATFORM: once, whichever of the ends comes first

    // AGENT-PLATFORM: the last preparation's directory, deleted when it is prepared again, so that an earlier copy (a video's can be
    // hundreds of megabytes, or the part a cancelled transcode wrote) doesn't wait for the screen to close
    private val lastPreparation = AtomicReference<TempDirectory?>(null)

    @Composable
    override fun present(): AttachmentsPreviewState {
        val coroutineScope = rememberCoroutineScope()

        val sendActionState = remember {
            mutableStateOf<SendActionState>(SendActionState.Idle)
        }
        var canEditImage by remember { mutableStateOf(false) }
        var imageEditorState by remember { mutableStateOf<AttachmentImageEditorState?>(null) }
        var isApplyingImageEdits by remember { mutableStateOf(false) }
        var displayImageEditError by remember { mutableStateOf(false) }
        var editedTempFiles by remember { mutableStateOf<Map<Int, File>>(emptyMap()) }

        val markdownTextEditorState = rememberMarkdownTextEditorState(initialText = null, initialFocus = false)
        val textEditorState by rememberUpdatedState(
            TextEditorState.Markdown(markdownTextEditorState, isRoomEncrypted = null)
        )

        val ongoingSendAttachmentJob = remember { mutableStateOf<Job?>(null) }

        var currentIndex by remember { mutableIntStateOf(0) }

        var attachmentsAndEdits by remember {
            mutableStateOf(
                attachments.mapIndexed { index, attachment ->
                    AttachmentAndEdits(attachment, AttachmentImageEdits(), index = index) // AGENT-PLATFORM
                }
            )
        }

        val editedAttachments by remember {
            derivedStateOf {
                attachmentsAndEdits.map { it.attachment }.toImmutableList()
            }
        }

        var preprocessMediaJob by remember { mutableStateOf<Job?>(null) }
        // Every temporary file this screen produces, for as long as it is open.
        // AGENT-PLATFORM: deleted by releaseFiles, after any send under way, instead of left behind while an upload reads it
        val uploadDirectory = remember { outgoingFiles.newDirectory() }

        val mediaOptimizationSelectorPresenters = remember {
            attachments
                .filterIsInstance<Attachment.Media>()
                .mapIndexed { index, attachment ->
                    mediaOptimizationSelectorPresenterFactory.create(
                        index = index,
                        localMedia = attachment.localMedia,
                        sendAsFile = attachment.sendAsFile,
                    )
                }
        }
        // AGENT-PLATFORM: those of what is still to send, each keyed by its place, so that its state stays its own when one before it goes
        val mediaOptimizationSelectorStates by rememberUpdatedState(
            attachmentsAndEdits.map { item ->
                key(item.index) { mediaOptimizationSelectorPresenters[item.index].present() }
            }.toImmutableList()
        )

        val observableSendState = snapshotFlow { sendActionState.value }

        var displayFileTooLargeError by remember { mutableStateOf(false) }

        // AGENT-PLATFORM: the preview gone some other way (navigation, the room closed) releases its files too, after any send under way
        DisposableEffect(Unit) {
            onDispose { releaseFiles(uploadDirectory) }
        }

        LaunchedEffect(
            mediaOptimizationSelectorStates,
            imageEditorState,
            isApplyingImageEdits,
            editedAttachments,
        ) {
            // AGENT-PLATFORM: what is on its way is not prepared again under it, nor what failed while its failure is shown; what is left is
            // prepared again after a change. The send's end and this effect's start can come in either order, so the state is read too.
            if (outgoing.isSending || sendActionState.value.let { it is SendActionState.Failure || it == SendActionState.Done }) return@LaunchedEffect
            if (mediaOptimizationSelectorStates.any { it.displayMediaSelectorViews == true } ||
                imageEditorState != null ||
                isApplyingImageEdits
            ) {
                // If any of the media optimization selectors are displayed, we don't want to pre-process the media yet
                return@LaunchedEffect
            }
            // Once a send has been requested, re-preparing would move the state off Uploading and
            // pull the files out from under it on the way out.
            if (ongoingSendAttachmentJob.value?.isActive == true || sendActionState.value.isSendStarted()) {
                return@LaunchedEffect
            }
            // If the media optimization selector is not displayed, we can pre-process the media
            // to prepare it for sending. This is done to avoid blocking the UI thread when the
            // user clicks on the send button.
            val configs = mediaOptimizationSelectorStates.mapIndexed { index, mediaOptimizationSelectorState ->
                getAutoPreprocessMediaOptimizationConfig(
                    mediaAttachment = editedAttachments[index] as Attachment.Media,
                    mediaOptimizationSelectorState = mediaOptimizationSelectorState,
                )
            }
            preprocessMediaJob?.cancel()
            resetPreparedMedia(sendActionState)
            preprocessMediaJob = coroutineScope.launch(dispatchers.io) {
                preProcessAttachments(
                    attachments = editedAttachments,
                    mediaOptimizationConfigs = configs,
                    displayProgress = false,
                    into = uploadDirectory,
                    sendActionState = sendActionState,
                )
            }
        }

        // AGENT-PLATFORM: keyed on the picked item shown, which changes at the same place when one before it goes
        LaunchedEffect(attachmentsAndEdits.getOrNull(currentIndex)?.index) {
            val currentMedia = (attachmentsAndEdits.getOrNull(currentIndex)?.original as? Attachment.Media)?.localMedia // AGENT-PLATFORM
            if (currentMedia != null) {
                canEditImage = currentMedia.info.canEditImage() || attachmentImageEditor.canEdit(currentMedia)
            }
        }

        val maxUploadSize = mediaOptimizationSelectorStates.firstNotNullOfOrNull {
            it.maxUploadSize.dataOrNull()
        }
        LaunchedEffect(maxUploadSize) {
            if (maxUploadSize != null) {
                // If file size is not known, we're permissive and allow sending. The SDK will cancel the upload if needed.
                // AGENT-PLATFORM: what is left
                displayFileTooLargeError = attachmentsAndEdits.map { it.original }.any { attachment ->
                    when (attachment) {
                        is Attachment.Media -> {
                            val isImageFile = attachment.localMedia.info.isImageAttachment()
                            val isVideoFile = attachment.localMedia.info.mimeType.isMimeTypeVideo()
                            if (isImageFile || isVideoFile) {
                                false
                            } else {
                                val fileSize = attachment.localMedia.info.fileSize ?: 0L
                                maxUploadSize < fileSize
                            }
                        }
                    }
                }
            }
        }

        mediaOptimizationSelectorStates.forEach { mediaOptimizationSelectorState ->
            val videoSizeEstimations = mediaOptimizationSelectorState.videoSizeEstimations.dataOrNull()
            LaunchedEffect(videoSizeEstimations) {
                if (videoSizeEstimations != null) {
                    // Check if the video size estimations are too large for the max upload size
                    displayFileTooLargeError = videoSizeEstimations.none { it.canUpload }
                }
            }
        }

        fun handleEvent(event: AttachmentsPreviewEvent) {
            when (event) {
                is AttachmentsPreviewEvent.SendAttachment -> {
                    // AGENT-PLATFORM: a second tap while one is on its way sends nothing, so nothing goes twice
                    if (ongoingSendAttachmentJob.value?.isActive == true || outgoing.isSending || sendActionState.value == SendActionState.Done) return
                    // AGENT-PLATFORM: a retry after a partial send sends only what didn't go, as it was prepared
                    (sendActionState.value as? SendActionState.Failure)?.mediaInfos?.takeIf { it.isNotEmpty() }?.let {
                        sendActionState.value = SendActionState.Sending.ReadyToUpload(it)
                    }
                    ongoingSendAttachmentJob.value = coroutineScope.launch {
                        if (preprocessMediaJob?.isActive != true && sendActionState.value !is SendActionState.Sending.ReadyToUpload) {
                            val configs = mediaOptimizationSelectorStates.map {
                                MediaOptimizationConfig(
                                    compressImages = it.isImageOptimizationEnabled
                                        ?: mediaOptimizationConfigProvider.get().compressImages,
                                    videoCompressionPreset = it.selectedVideoPreset
                                        ?: mediaOptimizationConfigProvider.get().videoCompressionPreset,
                                )
                            }
                            preprocessMediaJob = coroutineScope.launch(dispatchers.io) {
                                preProcessAttachments(
                                    attachments = editedAttachments,
                                    mediaOptimizationConfigs = configs,
                                    displayProgress = true,
                                    into = uploadDirectory,
                                    sendActionState = sendActionState,
                                )
                            }
                        }

                        // If the processing was hidden before, make it visible now
                        if (sendActionState.value is SendActionState.Sending.Processing) {
                            sendActionState.value = SendActionState.Sending.Processing(displayProgress = true)
                        }

                        // Wait until the media is ready to be uploaded
                        val allMediaUploadInfos = observableSendState.firstInstanceOf<SendActionState.Sending.ReadyToUpload>().mediaInfos

                        // Pre-processing is done, send the attachment
                        val caption = markdownTextEditorState.getMessageMarkdown(mentionLinkBuilder)
                            .takeIf { it.isNotEmpty() }

                        val editedTempFilesToDelete = editedTempFiles
                        editedTempFiles = emptyMap()
                        // AGENT-PLATFORM: which picked item each prepared one is, so that each leaves the preview as it goes
                        val placeOf = allMediaUploadInfos.zip(attachmentsAndEdits.map { it.index })
                            .takeIf { allMediaUploadInfos.size == attachmentsAndEdits.size }
                            ?.toMap()
                            .orEmpty()
                        suspend fun onSent(info: MediaUploadInfo) {
                            val place = placeOf[info] ?: return
                            // On the main thread, where the screen's own changes (a swipe of the carousel) happen: no write of the
                            // send's thread can conflict with one of theirs, and the screen never sees the shorter list with the old
                            // position
                            withContext(dispatchers.main) {
                                // The last one isn't taken out: everything went, and the preview closes
                                if (attachmentsAndEdits.size > 1) {
                                    // Both in one snapshot, so that no recomposition sees one without the other
                                    Snapshot.withMutableSnapshot {
                                        val position = attachmentsAndEdits.indexOfFirst { it.index == place }
                                        attachmentsAndEdits = attachmentsAndEdits.filterNot { it.index == place }
                                        // The item shown stays shown when one before it goes
                                        currentIndex = (if (position in 0 until currentIndex) currentIndex - 1 else currentIndex)
                                            .coerceAtMost(attachmentsAndEdits.lastIndex)
                                    }
                                }
                            }
                        }

                        // Send the media using the session coroutine scope so it doesn't matter if this screen or the chat one are closed
                        // AGENT-PLATFORM: the job is kept, so that a second tap waits for it
                        outgoing.job = sessionCoroutineScope.launch(dispatchers.io) {
                            // AGENT-PLATFORM: on its way from here, whatever the number of items
                            sendActionState.value = SendActionState.Sending.Uploading(allMediaUploadInfos)
                            sendMedia(
                                mediaUploadInfos = allMediaUploadInfos,
                                caption = caption,
                                sendActionState = sendActionState,
                                inReplyToEventId = inReplyToEventId,
                                onSent = ::onSent, // AGENT-PLATFORM
                            )

                            // AGENT-PLATFORM: what didn't go keeps its prepared and edited files for the retry; they go once everything went,
                            // or with the preview (releaseFiles)
                            if (sendActionState.value == SendActionState.Done) {
                                uploadDirectory.delete()
                                // The picked media's temporary copies (a camera's photo) are the preview's to delete once all went
                                deletePickedCopies()
                            } else {
                                editedTempFiles = editedTempFilesToDelete + editedTempFiles
                            }
                        }
                    }
                }
                AttachmentsPreviewEvent.CancelAndDismiss -> {
                    displayFileTooLargeError = false
                    displayImageEditError = false
                    isApplyingImageEdits = false

                    // Cancel media preprocessing and sending
                    preprocessMediaJob?.cancel()
                    preprocessMediaJob = null
                    // AGENT-PLATFORM: what was prepared and edited goes, but only once a send under way has ended (it outlives the preview)
                    releaseFiles(uploadDirectory)
                    ongoingSendAttachmentJob.value?.cancel()

                    // Dismiss the screen
                    dismiss(
                        sendActionState = sendActionState, // AGENT-PLATFORM: the picked copies went with releaseFiles
                    )
                }
                AttachmentsPreviewEvent.CancelAndClearSendState -> {
                    // Cancel media sending
                    ongoingSendAttachmentJob.value?.let {
                        it.cancel()
                        ongoingSendAttachmentJob.value = null
                    }

                    val mediaUploadInfoList = sendActionState.value.mediaUploadInfoList()
                    sendActionState.value = if (mediaUploadInfoList != null) {
                        SendActionState.Sending.ReadyToUpload(mediaUploadInfoList)
                    } else {
                        SendActionState.Idle
                    }
                }
                AttachmentsPreviewEvent.OpenImageEditor -> {
                    // AGENT-PLATFORM: the picked item shown now, among what is left
                    val currentLocalMedia = (attachmentsAndEdits.getOrNull(currentIndex)?.original as? Attachment.Media)?.localMedia ?: return
                    val resolvedCanEditImage = canEditImage || currentLocalMedia.info.canEditImage()
                    if (resolvedCanEditImage) {
                        preprocessMediaJob?.cancel()
                        preprocessMediaJob = null
                        resetPreparedMedia(sendActionState)
                        imageEditorState = AttachmentImageEditorState(
                            localMedia = currentLocalMedia,
                            edits = attachmentsAndEdits[currentIndex].edits,
                            previewDebug = false,
                        )
                    }
                }
                AttachmentsPreviewEvent.CloseImageEditor -> {
                    imageEditorState = null
                }
                is AttachmentsPreviewEvent.UpdateImageCropRect -> {
                    val pendingState = imageEditorState ?: return
                    imageEditorState = pendingState.copy(
                        edits = pendingState.edits.copy(cropRect = event.cropRect)
                    )
                }
                AttachmentsPreviewEvent.RotateImageToTheLeft -> {
                    val pendingState = imageEditorState ?: return
                    imageEditorState = pendingState.copy(
                        edits = pendingState.edits.rotateAntiClockwise()
                    )
                }
                AttachmentsPreviewEvent.FlipImageHorizontally -> {
                    val pendingState = imageEditorState ?: return
                    imageEditorState = pendingState.copy(
                        edits = pendingState.edits.flipHorizontally()
                    )
                }
                AttachmentsPreviewEvent.FlipImageVertically -> {
                    val pendingState = imageEditorState ?: return
                    imageEditorState = pendingState.copy(
                        edits = pendingState.edits.flipVertically()
                    )
                }
                AttachmentsPreviewEvent.ResetImageEdits -> {
                    imageEditorState = imageEditorState?.copy(
                        edits = AttachmentImageEdits()
                    )
                }
                AttachmentsPreviewEvent.ApplyImageEdits -> {
                    val pendingState = imageEditorState ?: return
                    if (!pendingState.edits.hasChanges) {
                        // AGENT-PLATFORM: edited files by the picked item's place, which stays when another goes
                        val place = attachmentsAndEdits[currentIndex].index
                        editedTempFiles[place]?.safeDelete()
                        editedTempFiles = editedTempFiles - place
                        // Back to the source: the edited file it was pointing at has just been deleted (upstream's fix, by the item's place)
                        attachmentsAndEdits = attachmentsAndEdits.toMutableList().also {
                            // AGENT-PLATFORM
                            it[currentIndex] = it[currentIndex].let { item -> item.copy(attachment = item.original, edits = pendingState.edits) }
                        }.toImmutableList()
                        imageEditorState = null
                        resetPreparedMedia(sendActionState)
                        return
                    }
                    isApplyingImageEdits = true
                    displayImageEditError = false
                    coroutineScope.launch {
                        val result = withContext(dispatchers.io) {
                            attachmentImageEditor.exportEdits(
                                localMedia = pendingState.localMedia,
                                edits = pendingState.edits,
                                into = uploadDirectory,
                            )
                        }
                        result.fold(
                            onSuccess = { editedMedia ->
                                // AGENT-PLATFORM: by the picked item's place
                                val place = attachmentsAndEdits[currentIndex].index
                                editedTempFiles[place]?.safeDelete()
                                editedTempFiles = editedTempFiles + (place to editedMedia.file)
                                val currentAttachment = Attachment.Media(editedMedia.localMedia)
                                attachmentsAndEdits = attachmentsAndEdits.toMutableList().also {
                                    it[currentIndex] = it[currentIndex].copy(attachment = currentAttachment, edits = pendingState.edits) // AGENT-PLATFORM
                                }.toImmutableList()
                                imageEditorState = null
                                resetPreparedMedia(sendActionState)
                            },
                            onFailure = {
                                Timber.e(it, "Failed to apply image edits")
                                displayImageEditError = true
                            }
                        )
                        isApplyingImageEdits = false
                    }
                }
                AttachmentsPreviewEvent.ClearImageEditError -> {
                    displayImageEditError = false
                }
                is AttachmentsPreviewEvent.SetCurrentCarouselIndex -> {
                    currentIndex = event.index
                }
            }
        }

        return AttachmentsPreviewState(
            attachments = editedAttachments,
            imageEditorState = imageEditorState,
            canEditImage = canEditImage,
            isApplyingImageEdits = isApplyingImageEdits,
            displayImageEditError = displayImageEditError,
            sendActionState = sendActionState.value,
            textEditorState = textEditorState,
            mediaOptimizationSelectorState = mediaOptimizationSelectorStates[currentIndex],
            displayFileTooLargeError = displayFileTooLargeError,
            currentIndex = currentIndex,
            eventSink = ::handleEvent,
        )
    }

    private suspend fun getAutoPreprocessMediaOptimizationConfig(
        mediaAttachment: Attachment.Media,
        mediaOptimizationSelectorState: MediaOptimizationSelectorState,
    ): MediaOptimizationConfig {
        return if (mediaAttachment.sendAsFile) {
            // If we're sending the media as a file, we can skip image compression and we should select the highest video compression preset that still fits
            // the upload limit (if the estimations are available)
            val videoCompressionPreset = videoCompressionPresetSelector.selectBestVideoPreset(
                expectedVideoPreset = VideoCompressionPreset.HIGH,
                videoSizeEstimations = mediaOptimizationSelectorState.videoSizeEstimations,
            ).dataOrNull() ?: VideoCompressionPreset.HIGH

            MediaOptimizationConfig(
                compressImages = false,
                videoCompressionPreset = videoCompressionPreset,
            )
        } else {
            MediaOptimizationConfig(
                compressImages = mediaOptimizationSelectorState.isImageOptimizationEnabled
                    ?: mediaOptimizationConfigProvider.get().compressImages,
                videoCompressionPreset = mediaOptimizationSelectorState.selectedVideoPreset
                    ?: mediaOptimizationConfigProvider.get().videoCompressionPreset,
            )
        }
    }

    private suspend fun preProcessAttachments(
        attachments: List<Attachment>,
        mediaOptimizationConfigs: List<MediaOptimizationConfig>,
        displayProgress: Boolean,
        into: TempDirectory,
        sendActionState: MutableState<SendActionState>,
    ) {
        sendActionState.value = SendActionState.Sending.Processing(displayProgress = displayProgress)
        val preparation = into.newChild().also { lastPreparation.set(it) } // AGENT-PLATFORM: see lastPreparation
        val mediaUploadInfos = mutableListOf<MediaUploadInfo>()
        attachments.forEachIndexed { index, attachment ->
            when (attachment) {
                is Attachment.Media -> {
                    mediaSender.preProcessMedia(
                        uri = attachment.localMedia.uri,
                        into = preparation.newChild(), // AGENT-PLATFORM
                        mimeType = attachment.localMedia.info.mimeType,
                        mediaOptimizationConfig = mediaOptimizationConfigs[index],
                    ).fold(
                        onSuccess = { mediaUploadInfo ->
                            Timber.d("Media ${mediaUploadInfo.file.path.orEmpty().hash()} finished processing")
                            mediaUploadInfos.add(mediaUploadInfo)
                        },
                        onFailure = {
                            Timber.e(it, "Failed to pre-process media")
                            if (it is CancellationException) {
                                throw it
                            } else {
                                sendActionState.value = SendActionState.Failure(it, emptyList())
                                return
                            }
                        }
                    )
                }
            }
        }
        sendActionState.value = SendActionState.Sending.ReadyToUpload(mediaUploadInfos)
    }

    /** Leaves the screen, releasing the sources it was given; its own files go with the directory. */
    private fun dismiss(
        sendActionState: MutableState<SendActionState>,
    ) {
        // AGENT-PLATFORM: the picked copies, the prepared and the edited files go through releaseFiles, after any send under way
        sendActionState.value = SendActionState.Done
        onDoneListener()
    }

    /**
     * AGENT-PLATFORM: the preview is going. Everything it prepared or edited (its [uploadDirectory]) is deleted, with the temporary copies
     * of what was picked: now when nothing is being sent, else once the send has ended, as it goes on without the preview and needs its
     * files until then.
     */
    private fun releaseFiles(uploadDirectory: TempDirectory) {
        fun release() {
            uploadDirectory.delete()
            deletePickedCopies()
        }
        val job = outgoing.job
        if (job?.isActive == true) {
            job.invokeOnCompletion { release() }
        } else {
            release()
        }
    }

    // AGENT-PLATFORM: the picked media's temporary copies (a camera's photo.jpg, a recorded video.mp4); others' files are left alone by
    // the deleter
    private fun deletePickedCopies() {
        if (!arePickedCopiesDeleted.compareAndSet(false, true)) return
        attachments.forEach { (it as? Attachment.Media)?.let { media -> temporaryUriDeleter.delete(media.localMedia.uri) } }
    }

    private fun resetPreparedMedia(sendActionState: MutableState<SendActionState>) {
        lastPreparation.getAndSet(null)?.delete() // AGENT-PLATFORM: see lastPreparation
        sendActionState.value = SendActionState.Idle
    }

    private suspend fun sendMedia(
        mediaUploadInfos: List<MediaUploadInfo>,
        caption: String?,
        sendActionState: MutableState<SendActionState>,
        inReplyToEventId: EventId?,
        onSent: suspend (MediaUploadInfo) -> Unit,
    ) {
        // AGENT-PLATFORM: one album, or one by one with the caption and the reply on the first; a failed item stops nothing, and the
        // preview keeps only what didn't go (W3 § 8.2, A15 § 9.2)
        val failure = outgoing.send(mediaUploadInfos, caption, inReplyToEventId) { sent -> onSent(sent) }
        if (failure == null) {
            sendActionState.value = SendActionState.Done
            onDoneListener()
        } else {
            sendActionState.value = SendActionState.Failure(failure.error, failure.unsent)
        }
    }
}
