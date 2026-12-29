/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.edit

import android.Manifest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AvatarEdit
import io.element.android.libraries.agents.api.model.EditSchema
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.androidutils.file.OutgoingFiles
import io.element.android.libraries.androidutils.file.TemporaryUriDeleter
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.ui.media.AvatarAction
import io.element.android.libraries.mediapickers.api.PickerProvider
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfigProvider
import io.element.android.libraries.mediaupload.api.MediaPreProcessor
import io.element.android.libraries.permissions.api.PermissionsEvent
import io.element.android.libraries.permissions.api.PermissionsPresenter
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * An agent's name and picture (W5 § 4.2). What the person didn't touch follows the server, also after a failed save; what they did
 * keeps their edit.
 */
@AssistedInject
class AgentEditPresenter(
    @Assisted private val agentId: AgentId,
    private val store: AgentsStore,
    private val repository: AgentsRepository,
    private val matrixClient: MatrixClient,
    private val pickerProvider: PickerProvider,
    private val mediaPreProcessor: MediaPreProcessor,
    private val temporaryUriDeleter: TemporaryUriDeleter,
    private val outgoingFiles: OutgoingFiles,
    private val mediaOptimizationConfigProvider: MediaOptimizationConfigProvider,
    permissionsPresenterFactory: PermissionsPresenter.Factory,
) : Presenter<AgentEditState> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId): AgentEditPresenter
    }

    private val cameraPermissionPresenter = permissionsPresenterFactory.create(Manifest.permission.CAMERA)
    private var pendingPermissionRequest = false

    @Composable
    override fun present(): AgentEditState {
        val coroutineScope = rememberCoroutineScope()
        val cameraPermissionState = cameraPermissionPresenter.present()
        val agentResource = remember { AgentsResource.Agent(agentId) }
        val schemaResource = remember { AgentsResource.EditSchema(agentId) }
        val agent by store.collectShown(agentResource)
        val schema by store.collectShown(schemaResource)
        val spaces by remember { store.read(AgentsResource.Spaces) }.collectAsState()

        // The form opens filled from what is held: the agent if it was read, else the tab's card
        val detail = agent.valueOrNull()?.detail
        val card = spaces.valueOrNull()?.card(agentId)
        val serverName = detail?.displayName ?: card?.displayName.orEmpty()
        val serverAvatar = detail?.avatarUrl ?: card?.avatarUrl
        val userId = detail?.userId ?: card?.userId

        // `null`: untouched, so it follows the server
        var editedName by rememberSaveable { mutableStateOf<String?>(null) }
        var isAvatarEdited by rememberSaveable { mutableStateOf(false) }
        var localAvatarUri by rememberSaveable { mutableStateOf<String?>(null) }
        // An upload outlives a refused save: the same picture isn't sent twice
        var uploadedUri by rememberSaveable { mutableStateOf<String?>(null) }
        var uploadedMxc by rememberSaveable { mutableStateOf<String?>(null) }
        val save: MutableState<AsyncAction<Unit>> = remember { mutableStateOf(AsyncAction.Uninitialized) }

        val bounds = schema.toBounds()
        val name = editedName ?: serverName
        val isNameChanged = editedName != null && editedName?.trim() != serverName.trim()
        val avatarUrl = if (isAvatarEdited) localAvatarUri else serverAvatar
        val hasChanges = isNameChanged || isAvatarEdited
        val canSave = bounds is AsyncData.Success &&
            AgentTextLength.isValid(name, bounds.data) &&
            !save.value.isLoading() &&
            hasChanges

        fun pick(uri: String) {
            if (localAvatarUri != uploadedUri) temporaryUriDeleter.delete(localAvatarUri?.toUri())
            localAvatarUri = uri
            isAvatarEdited = true
        }
        val cameraPicker = pickerProvider.registerCameraPhotoPicker { uri -> uri?.let { pick(it.toString()) } }
        val galleryPicker = pickerProvider.registerGalleryImagePicker { uri -> uri?.let { pick(it.toString()) } }
        LaunchedEffect(cameraPermissionState.permissionGranted) {
            if (cameraPermissionState.permissionGranted && pendingPermissionRequest) {
                pendingPermissionRequest = false
                cameraPicker.launch()
            }
        }

        fun saveChanges() = coroutineScope.launch {
            if (!canSave) return@launch
            save.value = AsyncAction.Loading
            val avatarEdit = when {
                !isAvatarEdited -> null
                localAvatarUri == null -> AvatarEdit.Remove
                else -> {
                    val uri = localAvatarUri!!
                    val mxc = uploadedMxc.takeIf { uploadedUri == uri } ?: upload(uri)
                    if (mxc == null) {
                        // Nothing was sent
                        save.value = AsyncAction.Failure(AgentEditFailure(AgentEditFailure.Reason.AvatarUpload))
                        return@launch
                    }
                    uploadedUri = uri
                    uploadedMxc = mxc
                    AvatarEdit.Set(mxc)
                }
            }
            val edit = AgentEdit(displayName = name.trim().takeIf { isNameChanged }, avatar = avatarEdit)
            when (val result = repository.editAgent(agentId, edit)) {
                is AgentsResult.Success -> {
                    temporaryUriDeleter.delete(localAvatarUri?.toUri())
                    save.value = AsyncAction.Success(Unit)
                }
                is AgentsResult.Failure -> {
                    save.value = AsyncAction.Failure(AgentEditFailure(result.error.toReason()))
                    store.reread(agentResource)
                }
            }
        }

        fun handleEvent(event: AgentEditEvent) {
            when (event) {
                is AgentEditEvent.NameChanged -> {
                    val max = (bounds as? AsyncData.Success)?.data?.max
                    if (max != null) editedName = AgentTextLength.cut(event.name, max)
                }
                is AgentEditEvent.HandleAvatarAction -> when (event.action) {
                    AvatarAction.ChoosePhoto -> galleryPicker.launch()
                    AvatarAction.TakePhoto -> if (cameraPermissionState.permissionGranted) {
                        cameraPicker.launch()
                    } else {
                        pendingPermissionRequest = true
                        cameraPermissionState.eventSink(PermissionsEvent.RequestPermissions)
                    }
                    AvatarAction.Remove -> {
                        if (localAvatarUri != uploadedUri) temporaryUriDeleter.delete(localAvatarUri?.toUri())
                        localAvatarUri = null
                        isAvatarEdited = serverAvatar != null
                    }
                }
                AgentEditEvent.Save -> saveChanges()
                AgentEditEvent.Back -> save.value = if (!hasChanges || save.value == AsyncAction.ConfirmingCancellation) {
                    temporaryUriDeleter.delete(localAvatarUri?.toUri())
                    AsyncAction.Success(Unit)
                } else {
                    AsyncAction.ConfirmingCancellation
                }
                AgentEditEvent.RetryBounds -> coroutineScope.launch { store.reread(schemaResource) }
                AgentEditEvent.ClearError -> save.value = AsyncAction.Uninitialized
            }
        }

        return AgentEditState(
            avatarId = userId?.value ?: agentId.value,
            userId = userId,
            name = name,
            nameBounds = bounds,
            avatarUrl = avatarUrl,
            avatarActions = listOfNotNull(
                AvatarAction.TakePhoto,
                AvatarAction.ChoosePhoto,
                AvatarAction.Remove.takeIf { avatarUrl != null },
            ).toImmutableList(),
            canSave = canSave,
            save = save.value,
            cameraPermissionState = cameraPermissionState,
            eventSink = ::handleEvent,
        )
    }

    /** The picture made small and sent to the homeserver; `null` when that failed. */
    private suspend fun upload(uri: String): String? = runCatchingExceptions {
        // Everything the pre-processor makes goes into this directory, deleted whatever happens
        val directory = outgoingFiles.newDirectory()
        try {
            val processed = mediaPreProcessor.process(
                uri = uri.toUri(),
                mimeType = MimeTypes.Jpeg,
                into = directory,
                mediaOptimizationConfig = mediaOptimizationConfigProvider.get(),
            ).getOrThrow()
            matrixClient.uploadMedia(MimeTypes.Jpeg, processed.file.readBytes()).getOrThrow()
        } finally {
            directory.delete()
        }
    }.onFailure { Timber.w(it, "Couldn't upload the agent's picture") }.getOrNull()
}

private fun AgentsRead<EditSchema>.toBounds(): AsyncData<TextBounds> = when (this) {
    AgentsRead.Loading -> AsyncData.Loading()
    is AgentsRead.Failed -> AsyncData.Failure(IllegalStateException("The edit form couldn't be read"))
    is AgentsRead.Loaded -> AsyncData.Success(value.displayName)
}

/** Only the name's refusals say more than that the save failed; never the server's own words (W5 § 1.1). */
private fun AgentsError.toReason(): AgentEditFailure.Reason = when (this) {
    AgentsError.DisplayNameReserved -> AgentEditFailure.Reason.NameReserved
    AgentsError.DisplayNameInvalidCharacters -> AgentEditFailure.Reason.NameInvalidCharacters
    AgentsError.DisplayNameUnchecked -> AgentEditFailure.Reason.NameUnchecked
    else -> AgentEditFailure.Reason.Save
}
