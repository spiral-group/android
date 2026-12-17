/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.blocked

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.BlockedContact
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList

/** The people one agent blocks (W5 § 4.7), newest first: its own list, not the person's Block user. */
@Immutable
data class AgentBlockedState(
    /** For the texts that name it; empty until the agent or its card is known. */
    val agentName: String,
    val list: BlockedListState,
    /** Whose unblock is on its way: one at a time, a spinner in their row. */
    val unblocking: String?,
    /** Asked about before it is done. */
    val confirming: BlockedContact?,
    val line: SyncLine?,
    val snackbarMessage: SnackbarMessage?,
    val eventSink: (AgentBlockedEvent) -> Unit,
)

@Immutable
sealed interface BlockedListState {
    data object Loading : BlockedListState

    data object Failed : BlockedListState

    data object Empty : BlockedListState

    data class Rows(val items: ImmutableList<BlockedContact>, val more: LoadMore) : BlockedListState
}

/** What follows the last row. */
@Immutable
enum class LoadMore {
    /** The list is whole. */
    None,

    /** The next page is read when the end comes into view. */
    Ready,
    Loading,

    /** With Retry. */
    Failed,
}

sealed interface AgentBlockedEvent {
    data class Unblock(val contact: BlockedContact) : AgentBlockedEvent

    data object Confirm : AgentBlockedEvent

    data object Cancel : AgentBlockedEvent

    data object LoadMore : AgentBlockedEvent

    data object Retry : AgentBlockedEvent
}
