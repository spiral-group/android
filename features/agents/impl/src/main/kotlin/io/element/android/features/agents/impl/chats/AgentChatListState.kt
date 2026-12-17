/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.chats

import androidx.compose.runtime.Immutable
import io.element.android.features.agents.impl.detail.AgentChatsState
import io.element.android.libraries.platformsync.api.SyncLine

/** An agent's chats on a screen of their own (W5 § 4.4), as its page lists them. */
@Immutable
data class AgentChatListState(
    val chats: AgentChatsState,
    /** The agent is gone: the screen closes once. */
    val isGone: Boolean,
    val line: SyncLine?,
    val eventSink: (AgentChatListEvent) -> Unit,
)

sealed interface AgentChatListEvent {
    data object Retry : AgentChatListEvent
}
