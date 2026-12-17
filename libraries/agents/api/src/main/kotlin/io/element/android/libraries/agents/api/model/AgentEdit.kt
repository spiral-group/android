/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

/** What the person changed of an agent; `null` is left as it is. */
data class AgentEdit(
    val displayName: String? = null,
    val avatar: AvatarEdit? = null,
    val isPaused: Boolean? = null,
    val isShownInSearch: Boolean? = null,
    val voiceLanguage: VoiceLanguage? = null,
    val visitorPolicy: VisitorPolicy? = null,
    val ownerDisplayName: String? = null,
    val tone: String? = null,
    val greeting: String? = null,
    val visitorGreeting: String? = null,
)

sealed interface AvatarEdit {
    data class Set(val mxc: String) : AvatarEdit

    data object Remove : AvatarEdit
}
