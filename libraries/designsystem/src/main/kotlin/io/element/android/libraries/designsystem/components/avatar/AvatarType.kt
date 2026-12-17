/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.components.avatar

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
sealed interface AvatarType {
    data object User : AvatarType

    data class Room(
        val isTombstoned: Boolean = false,
        val heroes: ImmutableList<AvatarData> = persistentListOf(),
        val isDm: Boolean = false, // AGENT-PLATFORM
    ) : AvatarType {
        // AGENT-PLATFORM: a chat with one is drawn as that person, also while who it is isn't known. With two or more others it is a group.
        val isPerson: Boolean = isDm && heroes.size <= 1 && !isTombstoned
    }

    data class Space(
        val isTombstoned: Boolean = false,
    ) : AvatarType
}
