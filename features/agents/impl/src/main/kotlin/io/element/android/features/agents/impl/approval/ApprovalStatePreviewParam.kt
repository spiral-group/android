/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.agents.impl.common.ProfileName
import io.element.android.features.agents.impl.common.RoomLabel
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.agents.api.rules.AfterAlert
import io.element.android.libraries.agents.api.rules.ApprovalAlert
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.api.rules.ApprovalEscalation
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import io.element.android.libraries.agents.api.model.ApprovalState as CardState

class ApprovalStatePreviewParam : PreviewParameterProvider<ApprovalState> {
    override val values: Sequence<ApprovalState>
        get() = sequenceOf(
            anApprovalState(load = ApprovalLoad.Loading, canDecide = false),
            anApprovalState(load = ApprovalLoad.Failed, canDecide = false),
            // Each kind
            anApprovalState(),
            anApprovalState(load = loaded(aCard(context = ApprovalContext.FirstContact(STRANGER), name = ProfileName.Reading))),
            anApprovalState(
                load = loaded(
                    aCard(context = ApprovalContext.ColdOutreach(STRANGER, persistentListOf("contains_link")), reason = "cold_outreach_first_contact")
                )
            ),
            anApprovalState(load = loaded(aCard(context = ApprovalContext.Generic(null), reason = "message_contains(flat, rent)"))),
            anApprovalState(load = loaded(aCard(context = ApprovalContext.Unknown("negotiation"), reason = "something_new"))),
            anApprovalState(load = loaded(aBlockRequest()), canEdit = false),
            anApprovalState(load = loaded(aBlockRequest()), decision = ApprovalDecisionState.Blocked, canDecide = false),
            anApprovalState(load = loaded(aBlockRequest(name = ProfileName.Reading, isDirect = false)), canEdit = false),
            // A block request that doesn't say whom: only Reject
            anApprovalState(
                load = loaded(aCard(context = ApprovalContext.Unknown("block_sender"), reason = "block_sender")),
                canApprove = false,
                canEdit = false
            ),
            // Editing, short and long
            anApprovalState(editing = ApprovalEditing("Hi! Ann is away this week.")),
            anApprovalState(editing = ApprovalEditing(LONG_DRAFT)),
            anApprovalState(editing = ApprovalEditing("  ")),
            // Closed
            anApprovalState(load = loaded(aCard(state = CardState.Approved, delivery = ApprovalMessageDelivery.Sent)), canDecide = false),
            anApprovalState(
                load = loaded(aCard(state = CardState.Edited("Hello, Ann will call you back."), delivery = ApprovalMessageDelivery.Sent)),
                canDecide = false,
            ),
            anApprovalState(load = loaded(aCard(state = CardState.Rejected)), canDecide = false),
            anApprovalState(load = loaded(aCard(state = CardState.Expired)), canDecide = false),
            anApprovalState(load = loaded(aCard(state = CardState.Unknown("withdrawn"))), canDecide = false),
            // Read again, and failed
            anApprovalState(load = loaded(aCard(), CardReread.Reading), canDecide = false),
            anApprovalState(load = loaded(aCard(), CardReread.Failed), canDecide = false),
            anApprovalState(decision = ApprovalDecisionState.Submitting(ApprovalDecision.Approve), canDecide = false),
            // Every alert
            anApprovalState(decision = ApprovalDecisionState.Alert(ApprovalAlert.SendFailed, AfterAlert.Close), canDecide = false),
            anApprovalState(
                load = loaded(aBlockRequest()),
                decision = ApprovalDecisionState.Alert(ApprovalAlert.BlockFailed, AfterAlert.Retry),
                canDecide = false
            ),
            anApprovalState(decision = ApprovalDecisionState.Alert(ApprovalAlert.TargetBlocked, AfterAlert.Close), canDecide = false),
            anApprovalState(decision = ApprovalDecisionState.Alert(ApprovalAlert.AgentPaused, AfterAlert.Stay), canDecide = false),
            anApprovalState(decision = ApprovalDecisionState.Alert(ApprovalAlert.AlreadyClosed, AfterAlert.Close), canDecide = false),
            anApprovalState(decision = ApprovalDecisionState.Alert(ApprovalAlert.NotFound, AfterAlert.Close), canDecide = false),
            anApprovalState(decision = ApprovalDecisionState.Alert(ApprovalAlert.Generic, AfterAlert.ReadAgain), canDecide = false),
            // 2,000 characters, and an MXID that has to wrap
            anApprovalState(load = loaded(aCard(draft = LONG_DRAFT, context = ApprovalContext.FirstContact(LONG_MXID), name = ProfileName.None))),
        )
}

private val PREVIEW_NOW = Instant.parse("2026-11-26T10:00:00Z")
private const val STRANGER = "@stranger:example.org"
private const val LONG_MXID = "@a.person.with.a.very.long.name.indeed:some.server.of.the.federation.example.org"
private val LONG_DRAFT = "Thanks for writing! Ann is away until Monday. ".repeat(43).take(2000)

/** A closed card, every way it can end, with what the platform says of its message (iOS 1.0.4): SpiralApprovalClosedPreview. */
internal class ApprovalStateClosedPreviewParam : PreviewParameterProvider<ApprovalState> {
    override val values: Sequence<ApprovalState>
        get() = sequenceOf(
            closed(CardState.Approved, ApprovalMessageDelivery.Sent),
            closed(CardState.Edited("Hello, Ann will call you back."), ApprovalMessageDelivery.Sent),
            closed(CardState.Approved, ApprovalMessageDelivery.NotSent),
            closed(CardState.Edited("Hello, Ann will call you back."), ApprovalMessageDelivery.NotSent),
            // Still sending: the plain outcome
            closed(CardState.Approved, ApprovalMessageDelivery.Sending),
            closed(CardState.Rejected, null),
            closed(CardState.Expired, null),
            // A closed block request, by the agent's blocks now (A19-3): blocked, approved and unblocked since, not blocked, nobody
            // blocked, and the first read of the blocks holding the top
            anApprovalState(load = loaded(aBlockRequest(state = CardState.Approved, blocksNow = true)), canDecide = false),
            anApprovalState(load = loaded(aBlockRequest(state = CardState.Approved, blocksNow = false)), canDecide = false),
            anApprovalState(load = loaded(aBlockRequest(state = CardState.Rejected, blocksNow = false)), canDecide = false),
            anApprovalState(load = loaded(aBlockRequest(state = CardState.Expired, blocksNow = false)), canDecide = false),
            anApprovalState(load = loaded(aBlockRequest(state = CardState.Approved, isReadingBlocks = true)), canDecide = false),
            anApprovalState(load = loaded(aBlockRequest(state = CardState.Expired, isReadingBlocks = true)), canDecide = false),
        )

    private fun closed(state: CardState, delivery: ApprovalMessageDelivery?) =
        anApprovalState(load = loaded(aCard(state = state, delivery = delivery)), canDecide = false)
}

internal fun loaded(card: ApprovalCard, reread: CardReread = CardReread.None) = ApprovalLoad.Loaded(card, reread)

private fun aCard(
    draft: String = "Hi! Ann is away this week; I'll pass your question on and she'll answer when she's back.",
    context: ApprovalContext = ApprovalContext.FirstContact(STRANGER),
    name: ProfileName = ProfileName.Name("Stranger Danger"),
    reason: String? = "personal_agent_first_contact",
    state: CardState = CardState.Pending,
    delivery: ApprovalMessageDelivery? = null,
) = ApprovalCard(
    approval = Approval(
        id = ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000a"),
        agentId = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01"),
        draftBody = draft,
        targetRoomId = "!dm:spiral.md",
        state = state,
        context = context,
        escalationReason = reason,
        escalation = ApprovalEscalation.of(reason, contextKind = null, hasVisitor = context is ApprovalContext.FirstContact),
        createdAt = PREVIEW_NOW - 1.hours,
        expiresAt = PREVIEW_NOW + 23.hours,
        decidedAt = if (state == CardState.Pending) null else PREVIEW_NOW - 5.minutes,
        decidedBy = null,
        messageDelivery = delivery,
    ),
    counterpart = context.counterpart?.let { Counterpart(it, name) },
    room = RoomLabel.AConversation,
    blockRoom = null,
)

internal fun aBlockRequest(
    name: ProfileName = ProfileName.Name("Spammer"),
    isDirect: Boolean = true,
    state: CardState = CardState.Pending,
    blocksNow: Boolean? = null,
    isReadingBlocks: Boolean = false,
): ApprovalCard {
    val context = ApprovalContext.BlockRequest(
        counterpart = "@spam:example.org",
        roomId = "!group:spiral.md",
        isDirect = isDirect,
        reason = "They sent the same link twelve times.",
        message = "Buy now!!! https://example.org",
    )
    return aCard(context = context, name = name, reason = "block_sender", state = state).copy(
        blockRoom = if (isDirect) BlockRoom.Direct else BlockRoom.Named("Book club"),
        agentBlocksThemNow = blocksNow,
        isReadingBlocks = isReadingBlocks,
    )
}

internal fun anApprovalState(
    load: ApprovalLoad = loaded(aCard()),
    editing: ApprovalEditing? = null,
    decision: ApprovalDecisionState = ApprovalDecisionState.Idle,
    canDecide: Boolean = true,
    canApprove: Boolean = canDecide,
    canEdit: Boolean = canApprove,
    eventSink: (ApprovalEvent) -> Unit = {},
) = ApprovalState(
    load = load,
    editing = editing,
    decision = decision,
    canDecide = canDecide,
    canApprove = canApprove,
    canEdit = canEdit,
    now = PREVIEW_NOW,
    isClosed = false,
    isClosedOnScreen = false,
    eventSink = eventSink,
)
