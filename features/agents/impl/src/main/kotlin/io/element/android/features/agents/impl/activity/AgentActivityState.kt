/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.activity

import androidx.compose.runtime.Immutable
import io.element.android.features.agents.impl.common.ActivityItem
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.platformsync.api.SyncLine
import kotlin.time.Instant

/** One agent's actions, newest first, by outcome (W5 § 8). */
@Immutable
data class AgentActivityState(
    val filter: ActivityFilter,
    val list: ActivityListState,
    /** For the relative times; it moves every 30 s while the page is open. */
    val now: Instant,
    val line: SyncLine?,
    val eventSink: (AgentActivityEvent) -> Unit,
)

sealed interface AgentActivityEvent {
    data class SelectFilter(val filter: ActivityFilter) : AgentActivityEvent

    data object LoadMore : AgentActivityEvent

    /** The first page failed, and the person tapped Retry. */
    data object Retry : AgentActivityEvent

    data class SelectItem(val item: ActivityItem) : AgentActivityEvent
}
