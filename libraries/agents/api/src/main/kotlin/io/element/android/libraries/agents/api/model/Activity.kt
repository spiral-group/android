/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Instant

/** A list that is read page by page. */
@Immutable
data class Paged<out T>(
    val items: ImmutableList<T>,
    /** Where the next page starts; `null` at the end. */
    val nextCursor: String?,
)

/** @property wire the server's name, `null` for no filter. */
@Immutable
enum class ActivityFilter(val wire: String?) {
    All(null),
    PendingConsent("pending_consent"),
    Executed("executed"),
    Failed("failed"),
}

@Immutable
enum class ActivityOutcome {
    Pending,
    Executed,
    Failed,
    Declined,
    Cancelled,
    Denied,
    Ignored,

    /** Newer than this build. */
    Other,
}

/** One action of an agent. Its input and its reasoning are not here: they are never shown. */
@Immutable
data class ActivityRow(
    val id: String,
    val agentId: AgentId,
    /** See [io.element.android.libraries.agents.api.rules.ActivityActionText]. */
    val capability: String,
    /** See [io.element.android.libraries.agents.api.rules.ActivityReasonText]. */
    val policyReason: String,
    val outcome: ActivityOutcome,
    val roomId: String?,
    val approvalId: ApprovalId?,
    val createdAt: Instant,
)
