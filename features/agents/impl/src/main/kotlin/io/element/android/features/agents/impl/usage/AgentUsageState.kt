/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.usage

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.AgentUsage
import io.element.android.libraries.agents.api.rules.LimitPage
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.platformsync.api.SyncLine
import kotlin.time.Instant

/** The agent's AI use against its limit (W5 § 4.6). */
@Immutable
data class AgentUsageState(
    val usage: AsyncData<UsagePage>,
    /** What the reset and pause lines are worded from: they say "today" or "tomorrow" by it. */
    val now: Instant,
    val line: SyncLine?,
    val eventSink: (AgentUsageEvent) -> Unit,
)

/** One read and what the page shows of it. */
@Immutable
data class UsagePage(val usage: AgentUsage, val page: LimitPage)

sealed interface AgentUsageEvent {
    data object Retry : AgentUsageEvent
}
