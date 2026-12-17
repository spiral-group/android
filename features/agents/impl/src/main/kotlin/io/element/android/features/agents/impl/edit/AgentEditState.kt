/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.edit

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.ui.media.AvatarAction
import io.element.android.libraries.permissions.api.PermissionsState
import kotlinx.collections.immutable.ImmutableList

/** The agent's name and picture (W5 § 4.2), opened filled from what is held of it. */
@Immutable
data class AgentEditState(
    /** Whose colour the avatar has: the agent's Matrix id once known. */
    val avatarId: String,
    /** Shown under the picture; `null` while neither the agent nor its card is held. */
    val userId: UserId?,
    val name: String,
    /** The name field is closed until they are known. */
    val nameBounds: AsyncData<TextBounds>,
    /** The picture as it will be saved: the agent's, a new one on the device, or none. */
    val avatarUrl: String?,
    val avatarActions: ImmutableList<AvatarAction>,
    val canSave: Boolean,
    /** A failure is an [AgentEditFailure]. */
    val save: AsyncAction<Unit>,
    val cameraPermissionState: PermissionsState,
    val eventSink: (AgentEditEvent) -> Unit,
)

/** Why a save failed, as the alert says it. */
class AgentEditFailure(val reason: Reason) : Exception() {
    enum class Reason {
        /** Nothing was sent. */
        AvatarUpload,

        /** The server refused, or didn't answer: no more is said. */
        Save,
        NameReserved,
        NameInvalidCharacters,
        NameUnchecked,
    }
}

sealed interface AgentEditEvent {
    data class NameChanged(val name: String) : AgentEditEvent

    data class HandleAvatarAction(val action: AvatarAction) : AgentEditEvent

    data object Save : AgentEditEvent

    /** Back, or Cancel while there is something to save. */
    data object Back : AgentEditEvent

    data object RetryBounds : AgentEditEvent

    data object ClearError : AgentEditEvent
}
