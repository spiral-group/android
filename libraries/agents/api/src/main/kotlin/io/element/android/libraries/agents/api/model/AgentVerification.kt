/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Instant

@Immutable
data class SasEmoji(
    val glyph: String,
    /** The English name, see [io.element.android.libraries.agents.api.rules.sasEmojiIndex]. */
    val name: String,
)

@Immutable
sealed interface AgentVerificationState {
    /** Nothing to compare yet. */
    data object Waiting : AgentVerificationState

    /** @property emojis exactly seven, in the order they are compared in. */
    data class Review(val emojis: ImmutableList<SasEmoji>) : AgentVerificationState

    data object AwaitingRemoteDone : AgentVerificationState

    data object Confirmed : AgentVerificationState

    data class Cancelled(val code: String?) : AgentVerificationState

    /** Newer than this build. */
    data object Unknown : AgentVerificationState

    val isTerminal: Boolean get() = this is Confirmed || this is Cancelled
}

/** Someone asks to verify an agent's device. */
@Immutable
data class AgentVerification(
    val id: VerificationId,
    val agentId: AgentId,
    val state: AgentVerificationState,
    val requesterId: String,
    val requesterDeviceId: String?,
    val createdAt: Instant,
)
