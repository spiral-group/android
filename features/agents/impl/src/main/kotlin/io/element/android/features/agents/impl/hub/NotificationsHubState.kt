/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.hub

import androidx.compose.runtime.Immutable
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.RoomLabel
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.model.VisitorMessage
import io.element.android.libraries.agents.api.model.VisitorMessageKind
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Instant

/** The bell (W5 § 3): what waits for the person, what the assistants kept of people they don't answer, and every agent's activity. */
@Immutable
data class NotificationsHubState(
    val needsAction: HubNeedsAction,
    /** Newest first; none while what waits is unread. */
    val visitors: ImmutableList<VisitorRow>,
    val activity: ActivityListState,
    /** Only once everything is read and there is nothing at all. */
    val isEmpty: Boolean,
    /** For the relative times; it moves every 30 s while the hub is open. */
    val now: Instant,
    val line: SyncLine?,
    val snackbarMessage: SnackbarMessage?,
    val eventSink: (NotificationsHubEvent) -> Unit,
)

@Immutable
sealed interface HubNeedsAction {
    /** Not read yet: nothing is drawn for it, the activity's placeholders are. */
    data object Unread : HubNeedsAction

    /** Nothing held and the read failed: the error with Retry, and no placeholder under it. */
    data object Failed : HubNeedsAction

    /** Newest first; may be empty. */
    data class Rows(val items: ImmutableList<NeedsActionRow>) : HubNeedsAction
}

/** A card or a verification that waits. A preview only: the card reads itself before anything can be decided. */
@Immutable
sealed interface NeedsActionRow {
    val key: String
    val createdAt: Instant

    data class Approval(
        val id: ApprovalId,
        /** `null` until the spaces are read. */
        val agentName: String?,
        /** The draft, trimmed and cut to 160. */
        val preview: String,
        val detail: ApprovalRowDetail?,
        override val createdAt: Instant,
    ) : NeedsActionRow {
        override val key: String get() = "approval_${id.value}"
    }

    data class Verification(
        val id: VerificationId,
        val requesterId: String,
        val deviceId: String?,
        override val createdAt: Instant,
    ) : NeedsActionRow {
        override val key: String get() = "verification_${id.value}"
    }
}

/** Whom or where a card is about: the counterpart's name, else their MXID, else the room. */
@Immutable
sealed interface ApprovalRowDetail {
    data class Person(val nameOrId: String) : ApprovalRowDetail

    data class Room(val label: RoomLabel) : ApprovalRowDetail
}

/** What an assistant kept of a person it doesn't answer. */
@Immutable
data class VisitorRow(
    val message: VisitorMessage,
    /** Their name once read, else their MXID. */
    val visitorName: String,
    /** Trimmed and cut to 160; none for a missed call or an empty one. */
    val text: String?,
    val agentName: String?,
) {
    val kind: VisitorMessageKind get() = message.kind
}

sealed interface NotificationsHubEvent {
    /** What waits and the activity are read again. */
    data object Retry : NotificationsHubEvent

    data object LoadMore : NotificationsHubEvent

    data class SelectApproval(val id: ApprovalId) : NotificationsHubEvent

    data class SelectVerification(val id: VerificationId) : NotificationsHubEvent

    data class SelectVisitor(val message: VisitorMessage) : NotificationsHubEvent

    data class DismissVisitor(val message: VisitorMessage) : NotificationsHubEvent
}
