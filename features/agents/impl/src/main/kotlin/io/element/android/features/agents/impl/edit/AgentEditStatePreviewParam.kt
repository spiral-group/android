/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.edit

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.ui.media.AvatarAction
import io.element.android.libraries.permissions.api.aPermissionsState
import kotlinx.collections.immutable.persistentListOf

internal class AgentEditStatePreviewParam : PreviewParameterProvider<AgentEditState> {
    override val values = sequenceOf(
        anAgentEditState(nameBounds = AsyncData.Loading(), canSave = false),
        anAgentEditState(),
        anAgentEditState(name = "Olena, the assistant who answers everyone kindly", canSave = false),
        anAgentEditState(save = AsyncAction.Failure(AgentEditFailure(AgentEditFailure.Reason.NameReserved))),
        anAgentEditState(save = AsyncAction.Failure(AgentEditFailure(AgentEditFailure.Reason.NameInvalidCharacters))),
        anAgentEditState(save = AsyncAction.Failure(AgentEditFailure(AgentEditFailure.Reason.NameUnchecked))),
        anAgentEditState(save = AsyncAction.Failure(AgentEditFailure(AgentEditFailure.Reason.AvatarUpload))),
        anAgentEditState(save = AsyncAction.ConfirmingCancellation),
        anAgentEditState(save = AsyncAction.Loading),
        anAgentEditState(nameBounds = AsyncData.Failure(IllegalStateException("The edit form couldn't be read")), canSave = false),
    )
}

internal fun anAgentEditState(
    name: String = "Olena",
    nameBounds: AsyncData<TextBounds> = AsyncData.Success(TextBounds(1, 64)),
    canSave: Boolean = true,
    save: AsyncAction<Unit> = AsyncAction.Uninitialized,
    eventSink: (AgentEditEvent) -> Unit = {},
) = AgentEditState(
    avatarId = "@assistant-olena:spiral.md",
    userId = UserId("@assistant-olena:spiral.md"),
    name = name,
    nameBounds = nameBounds,
    avatarUrl = null,
    avatarActions = persistentListOf(AvatarAction.TakePhoto, AvatarAction.ChoosePhoto),
    canSave = canSave,
    save = save,
    cameraPermissionState = aPermissionsState(showDialog = false),
    eventSink = eventSink,
)
