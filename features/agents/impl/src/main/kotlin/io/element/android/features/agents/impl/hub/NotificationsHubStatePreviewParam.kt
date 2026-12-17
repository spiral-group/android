/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.hub

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.agents.impl.blocked.LoadMore
import io.element.android.features.agents.impl.common.ActivityItem
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.RoomLabel
import io.element.android.libraries.agents.api.model.ActivityOutcome
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.model.VisitorMessage
import io.element.android.libraries.agents.api.model.VisitorMessageKind
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class NotificationsHubStatePreviewParam : PreviewParameterProvider<NotificationsHubState> {
    override val values: Sequence<NotificationsHubState>
        get() = sequenceOf(
            // Unread: the activity's placeholders
            aNotificationsHubState(),
            aNotificationsHubState(isEmpty = true, needsAction = HubNeedsAction.Rows(persistentListOf()), activity = ActivityListState.Empty),
            aNotificationsHubState(
                needsAction = HubNeedsAction.Rows(
                    persistentListOf(
                        anApprovalRow(),
                        aVerificationRow(),
                        anApprovalRow(id = "2", detail = ApprovalRowDetail.Room(RoomLabel.AConversation), longPreview = true)
                    )
                ),
                visitors = persistentListOf(aVisitorRow(), aVisitorRow(id = "call", kind = VisitorMessageKind.MissedCall, text = null)),
                activity = ActivityListState.Rows(someActivity(), LoadMore.None),
            ),
            aNotificationsHubState(needsAction = HubNeedsAction.Failed, line = SyncLine.NoConnection),
            aNotificationsHubState(
                needsAction = HubNeedsAction.Rows(persistentListOf(anApprovalRow())),
                activity = ActivityListState.Failed,
            ),
            aNotificationsHubState(
                needsAction = HubNeedsAction.Rows(persistentListOf()),
                activity = ActivityListState.Rows(someActivity(), LoadMore.Loading),
                line = SyncLine.Updating,
            ),
            aNotificationsHubState(
                needsAction = HubNeedsAction.Rows(persistentListOf()),
                visitors = persistentListOf(
                    aVisitorRow(id = "other", kind = VisitorMessageKind.Other, text = null),
                    aVisitorRow(id = "call", kind = VisitorMessageKind.MissedCall, text = null)
                ),
                activity = ActivityListState.Rows(someActivity(), LoadMore.Failed),
            ),
        )
}

private val PREVIEW_NOW = Instant.parse("2026-11-26T10:00:00Z")
private val AN_AGENT = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01")

internal fun aNotificationsHubState(
    needsAction: HubNeedsAction = HubNeedsAction.Unread,
    visitors: List<VisitorRow> = emptyList(),
    activity: ActivityListState = ActivityListState.Loading,
    isEmpty: Boolean = false,
    line: SyncLine? = null,
    eventSink: (NotificationsHubEvent) -> Unit = {},
) = NotificationsHubState(
    needsAction = needsAction,
    visitors = visitors.toImmutableList(),
    activity = activity,
    isEmpty = isEmpty,
    now = PREVIEW_NOW,
    line = line,
    snackbarMessage = null,
    eventSink = eventSink,
)

private fun anApprovalRow(
    id: String = "1",
    detail: ApprovalRowDetail? = ApprovalRowDetail.Person("Olena Kovalenko"),
    longPreview: Boolean = false,
) = NeedsActionRow.Approval(
    id = ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000$id"),
    agentName = "Ann's assistant",
    preview = if (longPreview) "Thanks for writing! ".repeat(8).trim().take(160) + "…" else "Hi! Ann is away this week; I'll pass your question on.",
    detail = detail,
    createdAt = PREVIEW_NOW - 5.minutes,
)

private fun aVerificationRow() = NeedsActionRow.Verification(
    id = VerificationId.of("01933f2a-7c2e-7b44-9a51-00000000000b"),
    requesterId = "@bob:spiral.md",
    deviceId = "QWERTYUIOP",
    createdAt = PREVIEW_NOW - 2.hours,
)

private fun aVisitorRow(
    id: String = "message",
    kind: VisitorMessageKind = VisitorMessageKind.Message,
    text: String? = "Is Ann free on Thursday? I'd like to talk about the flat.",
) = VisitorRow(
    message = VisitorMessage(id, AN_AGENT, kind, "@stranger:example.org", "!dm:spiral.md", text.orEmpty(), PREVIEW_NOW - 1.hours),
    visitorName = "Stranger",
    text = text,
    agentName = "Ann's assistant",
)

private fun someActivity() = persistentListOf(
    anActivityItem("1", "messenger.reply_in_room", "owner_bypass", ActivityOutcome.Executed, RoomLabel.Named("Family")),
    anActivityItem("2", "messenger.reply_in_room", "first_contact_with_unknown_visitor", ActivityOutcome.Pending, RoomLabel.AConversation),
    anActivityItem("3", "voice.record_call", "recording_covered", ActivityOutcome.Denied, null),
)

private fun anActivityItem(id: String, capability: String, reason: String, outcome: ActivityOutcome, room: RoomLabel?) = ActivityItem(
    row = ActivityRow(id, AN_AGENT, capability, reason, outcome, roomId = room?.let { "!r:spiral.md" }, approvalId = null, createdAt = PREVIEW_NOW - 3.hours),
    agentName = "Ann's assistant",
    room = room,
)
