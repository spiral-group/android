/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.activity

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.agents.impl.blocked.LoadMore
import io.element.android.features.agents.impl.common.ActivityItem
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.ActivityTarget
import io.element.android.features.agents.impl.common.RoomLabel
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.ActivityOutcome
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** iOS's states: loading, nothing yet, nothing waiting, rows, the next page, the first page failed; then a next page that failed. */
internal class AgentActivityStatePreviewParam : PreviewParameterProvider<AgentActivityState> {
    override val values = sequenceOf(
        anAgentActivityState(list = ActivityListState.Loading),
        anAgentActivityState(list = ActivityListState.Empty),
        anAgentActivityState(filter = ActivityFilter.PendingConsent, list = ActivityListState.Empty),
        anAgentActivityState(list = rows(LoadMore.None)),
        anAgentActivityState(list = rows(LoadMore.Loading)),
        anAgentActivityState(list = ActivityListState.Failed),
        anAgentActivityState(filter = ActivityFilter.Executed, list = rows(LoadMore.Failed)),
    )

    private fun rows(more: LoadMore) = ActivityListState.Rows(
        items = listOf(
            item("1", "messenger.reply_in_room", "relationship_approved", ActivityOutcome.Executed, 2.minutes, room = true),
            item("2", "messenger.reply_in_room", "first_contact_with_unknown_visitor", ActivityOutcome.Pending, 1.hours, approval = true),
            item("3", "messenger.reply_in_room", "blocked_visitor", ActivityOutcome.Denied, 1.days, room = true),
            item("4", "voice.record_call", "recording_covered", ActivityOutcome.Other, 2.days, room = true),
        ).toImmutableList(),
        more = more,
    )

    private fun item(
        id: String,
        capability: String,
        reason: String,
        outcome: ActivityOutcome,
        ago: Duration,
        room: Boolean = false,
        approval: Boolean = false,
    ) = ActivityItem(
        row = ActivityRow(
            id = id,
            agentId = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01"),
            capability = capability,
            policyReason = reason,
            outcome = outcome,
            roomId = "!club:spiral.md",
            approvalId = if (approval) ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000a") else null,
            createdAt = PREVIEW_NOW - ago,
        ),
        agentName = null,
        room = RoomLabel.Named("Book club"),
        opens = when {
            approval -> ActivityTarget.Approval(ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000a"))
            room -> ActivityTarget.Room(RoomId("!club:spiral.md"))
            else -> null
        },
    )
}

private val PREVIEW_NOW = Instant.parse("2026-11-25T10:00:00Z")

internal fun anAgentActivityState(
    filter: ActivityFilter = ActivityFilter.All,
    list: ActivityListState,
) = AgentActivityState(
    filter = filter,
    list = list,
    now = PREVIEW_NOW,
    line = null,
    eventSink = {},
)
