/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.approval

import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformProblemType
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.DecideRequest
import io.element.android.libraries.agentplatform.api.model.DecideResponse
import io.element.android.libraries.agentplatform.api.model.DeliveryResponse
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.Delivery
import io.element.android.libraries.agents.api.SettledMessage
import io.element.android.libraries.agents.api.SettledOutcome
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.agents.api.model.ApprovalState
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.impl.mapping.toAgentsResult
import io.element.android.libraries.agents.impl.mapping.toApproval
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import timber.log.Timber

/**
 * [sessionCoroutineScope] sends a decision, so a screen that closes doesn't cancel the request under way: the owner tapped, and an
 * aborted request can be a recorded one.
 */
internal class DefaultApprovalDecisions(
    private val client: AgentPlatformClient,
    private val inFlight: ApprovalsInFlight,
    private val sessionCoroutineScope: CoroutineScope,
) : ApprovalDecisions {
    override suspend fun fetch(id: ApprovalId): AgentsResult<Approval> =
        client.approvals.fetchApproval(id.value).toAgentsResult { it.toApproval() }

    override suspend fun decide(id: ApprovalId, decision: ApprovalDecision): DecideOutcome {
        val request = when (decision) {
            ApprovalDecision.Approve -> DecideRequest.Approve
            ApprovalDecision.Reject -> DecideRequest.Reject
            is ApprovalDecision.Edit -> {
                val body = decision.body.trim()
                // An empty message is not what anyone approved.
                if (body.isEmpty()) return DecideOutcome.NotActed(status = null)
                DecideRequest.Edit(body)
            }
        }
        if (!inFlight.add(id)) return DecideOutcome.InFlight
        val sending = sessionCoroutineScope.async { send(id, request) }
        sending.invokeOnCompletion { inFlight.remove(id) }
        return try {
            sending.await()
        } catch (e: CancellationException) {
            // The session ended under the request; or the caller went, and has no use for an answer.
            if (!currentCoroutineContext().isActive) throw e
            DecideOutcome.Unclear(status = null)
        }
    }

    /** Throws nothing but a cancellation: the session's scope would end with it. */
    private suspend fun send(id: ApprovalId, request: DecideRequest): DecideOutcome = try {
        client.approvals.decide(id.value, request).toOutcome()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The class only: a message can quote what was sent or read.
        Timber.tag("Agents").e("A decision broke: ${e.javaClass.simpleName}")
        DecideOutcome.Unclear(status = null)
    }

    override suspend fun settle(id: ApprovalId, decision: ApprovalDecision, me: UserId): SettledOutcome = when (val card = fetch(id)) {
        is AgentsResult.Failure -> if (card.error == AgentsError.ApprovalNotFound) SettledOutcome.NotFound else SettledOutcome.NoAnswer
        is AgentsResult.Success -> card.value.settled(decision, me)
    }

    private fun Approval.settled(decision: ApprovalDecision, me: UserId): SettledOutcome {
        if (state == ApprovalState.Pending) return SettledOutcome.StillPending
        val isAsDecided = decidedBy == me.value && when (decision) {
            ApprovalDecision.Approve -> state == ApprovalState.Approved || state is ApprovalState.Edited
            is ApprovalDecision.Edit -> state == ApprovalState.Edited(decision.body.trim())
            ApprovalDecision.Reject -> state == ApprovalState.Rejected
        }
        return when {
            !isAsDecided -> SettledOutcome.ClosedOtherwise
            messageDelivery == ApprovalMessageDelivery.Sending && !context.sendsNothing -> SettledOutcome.StillSending
            else -> SettledOutcome.DoneAsDecided(
                message = when {
                    context.sendsNothing || decision == ApprovalDecision.Reject -> SettledMessage.NoneToSend
                    // The platform's word only
                    else -> when (messageDelivery) {
                        ApprovalMessageDelivery.Sent -> SettledMessage.Sent
                        ApprovalMessageDelivery.NotSent -> SettledMessage.NotSent
                        ApprovalMessageDelivery.Sending, is ApprovalMessageDelivery.Unknown, null -> SettledMessage.NotKnown
                    }
                },
            )
        }
    }
}

private val ApprovalContext.sendsNothing: Boolean
    get() = this is ApprovalContext.BlockRequest

/** W5 § 11.4, step 1. What isn't certain is [DecideOutcome.Unclear]: being wrong about it costs one read. */
internal fun AgentPlatformResult<DecideResponse>.toOutcome(): DecideOutcome = when (this) {
    is AgentPlatformResult.Success -> DecideOutcome.Recorded(value.delivery.toDelivery())
    is AgentPlatformResult.Failure -> error.toOutcome()
}

private fun AgentPlatformError.toOutcome(): DecideOutcome = when (this) {
    is AgentPlatformError.Http -> toOutcome()
    is AgentPlatformError.Network -> if (mayHaveBeenSent) DecideOutcome.Unclear(null) else DecideOutcome.NotActed(null)
    // A success this build can't read: the decision landed.
    is AgentPlatformError.Decoding -> DecideOutcome.Unclear(null)
    is AgentPlatformError.InvalidRequest,
    is AgentPlatformError.NoPlatform -> DecideOutcome.NotActed(null)
}

private fun AgentPlatformError.Http.toOutcome(): DecideOutcome = when (status) {
    400, 403, 415, 422 -> DecideOutcome.Refused(status)
    401 -> DecideOutcome.Unauthorized
    404 -> if (problemType == AgentPlatformProblemType.ApprovalNotFound) DecideOutcome.NotFound else DecideOutcome.NotActed(status)
    409 -> when (problemType) {
        AgentPlatformProblemType.TargetBlocked -> DecideOutcome.TargetBlocked
        AgentPlatformProblemType.AgentPaused -> DecideOutcome.AgentPaused
        else -> DecideOutcome.AlreadyDecided
    }
    429 -> DecideOutcome.NotActed(status)
    else -> DecideOutcome.Unclear(status)
}

private fun DeliveryResponse.toDelivery(): Delivery = when (this) {
    DeliveryResponse.Applied -> Delivery.Applied
    is DeliveryResponse.Deferred -> Delivery.Deferred
    DeliveryResponse.NotSent -> Delivery.NotSent
    is DeliveryResponse.SendFailed -> Delivery.SendFailed
    is DeliveryResponse.Sent -> Delivery.Sent
    is DeliveryResponse.Unknown -> Delivery.Unknown(kind)
}
