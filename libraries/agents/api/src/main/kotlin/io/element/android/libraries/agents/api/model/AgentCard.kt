/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.core.UserId

@Immutable
enum class AgentKind {
    PersonalAssistant,

    /** Any other, also one newer than this build. */
    Other,
}

@Immutable
enum class AgentLifecycle {
    Active,
    Suspended,
    Archived,

    /** Newer than this build. */
    Other,
}

/** An agent as the list of them shows it. */
@Immutable
data class AgentCard(
    val id: AgentId,
    val userId: UserId,
    val displayName: String,
    val avatarUrl: String?,
    val kind: AgentKind,
    val lifecycle: AgentLifecycle,
    val isPaused: Boolean,
    /** `null` for a value newer than this build. */
    val isShownInSearch: Boolean?,
    val roomCount: Int,
    val toolCount: Int,
) {
    /** The card as the owner's edit answered it is now; its counts stay until the spaces are read again. */
    fun edited(detail: AgentDetail) = copy(
        displayName = detail.displayName,
        avatarUrl = detail.avatarUrl,
        lifecycle = detail.lifecycle,
        isPaused = detail.isPaused,
        isShownInSearch = detail.isShownInSearch,
    )
}
