/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.tab

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList

@Immutable
data class AgentsTabState(
    val content: AgentsTabContent,
    /** What waits for the person, on the bell; `null` before it was read, which is no counter and no 0. */
    val pendingCount: Int?,
    val line: SyncLine?,
    val eventSink: (AgentsTabEvent) -> Unit,
)

@Immutable
sealed interface AgentsTabContent {
    /** The spaces were never read. */
    data object Loading : AgentsTabContent

    /** No space yet, and the assistant is being set up. */
    data object Provisioning : AgentsTabContent

    /** The first read failed. */
    data object Failure : AgentsTabContent

    data class Loaded(val rows: ImmutableList<AgentsTabRow>) : AgentsTabContent
}

@Immutable
sealed interface AgentsTabRow {
    val key: String

    data class Agent(val card: AgentCard) : AgentsTabRow {
        override val key: String get() = "agent:${card.id}"
    }

    /** The assistant is on its way: never a blank list. */
    data object AssistantPending : AgentsTabRow {
        override val key: String get() = "pending"
    }

    /** A space whose agents were never read: not a space without agents. */
    data class SpaceFailed(val spaceId: String) : AgentsTabRow {
        override val key: String get() = "failed:$spaceId"
    }
}

sealed interface AgentsTabEvent {
    /** The failure's Retry, or a row that asks to read again. */
    data object Retry : AgentsTabEvent
}
