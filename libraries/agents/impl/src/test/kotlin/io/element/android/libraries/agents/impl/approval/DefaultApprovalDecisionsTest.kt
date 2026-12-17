/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.approval

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.ApprovalResponse
import io.element.android.libraries.agentplatform.api.model.ApprovalStateResponse
import io.element.android.libraries.agentplatform.api.model.DecideRequest
import io.element.android.libraries.agentplatform.api.model.DecideResponse
import io.element.android.libraries.agentplatform.api.model.DeliveryResponse
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeApprovalsApi
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.Delivery
import io.element.android.libraries.agents.api.SettledMessage
import io.element.android.libraries.agents.api.SettledOutcome
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.rules.AfterAlert
import io.element.android.libraries.agents.api.rules.ApprovalAlert
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.api.rules.DecideCardResult
import io.element.android.libraries.agents.impl.AN_APPROVAL_ID
import io.element.android.libraries.agents.impl.anApprovalResponse
import io.element.android.libraries.agents.impl.asSuccess
import io.element.android.libraries.agents.impl.httpFailure
import io.element.android.libraries.agents.impl.networkFailure
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import java.security.MessageDigest
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultApprovalDecisionsTest {
    private val sent = mutableListOf<DecideRequest>()
    private var answer: AgentPlatformResult<DecideResponse> = decided(DeliveryResponse.Sent("\$e"))
    private var card: AgentPlatformResult<ApprovalResponse> = anApprovalResponse().asSuccess()
    private var decideError: Exception? = null
    private val id = ApprovalId.of(AN_APPROVAL_ID)
    private val me = UserId("@ann:spiral.md")

    @Test
    fun `what each answer means`() = runTest {
        val decisions = createDecisions()
        val cases: List<Pair<AgentPlatformResult<DecideResponse>, DecideOutcome>> = listOf(
            decided(DeliveryResponse.Sent("\$e")) to DecideOutcome.Recorded(Delivery.Sent),
            decided(DeliveryResponse.NotSent) to DecideOutcome.Recorded(Delivery.NotSent),
            decided(DeliveryResponse.SendFailed("reason")) to DecideOutcome.Recorded(Delivery.SendFailed),
            decided(DeliveryResponse.Deferred("x")) to DecideOutcome.Recorded(Delivery.Deferred),
            decided(DeliveryResponse.Applied) to DecideOutcome.Recorded(Delivery.Applied),
            // Newer than this build, and recorded all the same.
            decided(DeliveryResponse.Unknown("queued")) to DecideOutcome.Recorded(Delivery.Unknown("queued")),
            httpFailure(409, "/errors/target-blocked") to DecideOutcome.TargetBlocked,
            httpFailure(409, "/errors/agent-paused") to DecideOutcome.AgentPaused,
            httpFailure(409, "/errors/conflict") to DecideOutcome.AlreadyDecided,
            httpFailure(409, "/errors/made-up") to DecideOutcome.AlreadyDecided,
            httpFailure(404, "/errors/approval-not-found") to DecideOutcome.NotFound,
            httpFailure(404, "/errors/not-found") to DecideOutcome.NotActed(404),
            httpFailure(404) to DecideOutcome.NotActed(404),
            httpFailure(429) to DecideOutcome.NotActed(429),
            httpFailure(401) to DecideOutcome.Unauthorized,
            httpFailure(400) to DecideOutcome.Refused(400),
            httpFailure(403) to DecideOutcome.Refused(403),
            httpFailure(415) to DecideOutcome.Refused(415),
            httpFailure(422) to DecideOutcome.Refused(422),
            // The decision is written before what can end in these.
            httpFailure(500) to DecideOutcome.Unclear(500),
            httpFailure(502) to DecideOutcome.Unclear(502),
            httpFailure(503) to DecideOutcome.Unclear(503),
            httpFailure(504) to DecideOutcome.Unclear(504),
            // Not in the table: never taken for "nothing happened".
            httpFailure(307) to DecideOutcome.Unclear(307),
            httpFailure(408) to DecideOutcome.Unclear(408),
            httpFailure(418) to DecideOutcome.Unclear(418),
            networkFailure(mayHaveBeenSent = true) to DecideOutcome.Unclear(null),
            networkFailure(mayHaveBeenSent = false) to DecideOutcome.NotActed(null),
            AgentPlatformResult.Failure(AgentPlatformError.Decoding("SerializationException")) to DecideOutcome.Unclear(null),
            AgentPlatformResult.Failure(AgentPlatformError.NoPlatform()) to DecideOutcome.NotActed(null),
            AgentPlatformResult.Failure(AgentPlatformError.InvalidRequest("x")) to DecideOutcome.NotActed(null),
        )
        for ((given, expected) in cases) {
            answer = given
            assertWithMessage("$given").that(decisions.decide(id, ApprovalDecision.Approve)).isEqualTo(expected)
        }
        // Once each: none of them is sent again by itself.
        assertThat(sent).hasSize(cases.size)
    }

    @Test
    fun `what is sent is what was tapped, and an edit is trimmed and never empty`() = runTest {
        val decisions = createDecisions()
        decisions.decide(id, ApprovalDecision.Approve)
        decisions.decide(id, ApprovalDecision.Reject)
        decisions.decide(id, ApprovalDecision.Edit("  New words\n"))
        assertThat(decisions.decide(id, ApprovalDecision.Edit(" \n "))).isEqualTo(DecideOutcome.NotActed(null))
        assertThat(sent).containsExactly(DecideRequest.Approve, DecideRequest.Reject, DecideRequest.Edit("New words")).inOrder()
    }

    @Test
    fun `one decision per card is on its way, whoever asks`() = runTest {
        val inFlight = ApprovalsInFlight()
        val fromCard = createDecisions(inFlight)
        val fromNotification = createDecisions(inFlight)
        val first = async { fromCard.decide(id, ApprovalDecision.Approve) }
        runCurrent()
        assertThat(fromCard.decide(id, ApprovalDecision.Approve)).isEqualTo(DecideOutcome.InFlight)
        assertThat(fromNotification.decide(id, ApprovalDecision.Reject)).isEqualTo(DecideOutcome.InFlight)
        // Another card is.
        assertThat(fromCard.decide(ApprovalId.of("other"), ApprovalDecision.Approve)).isEqualTo(DecideOutcome.Recorded(Delivery.Sent))
        assertThat(first.await()).isEqualTo(DecideOutcome.Recorded(Delivery.Sent))
        assertThat(sent).hasSize(2)

        // The way is free again, also after a failure.
        answer = networkFailure()
        assertThat(fromNotification.decide(id, ApprovalDecision.Approve)).isEqualTo(DecideOutcome.NotActed(null))
        assertThat(fromCard.decide(id, ApprovalDecision.Approve)).isEqualTo(DecideOutcome.NotActed(null))
    }

    @Test
    fun `a screen that closes takes nothing back`() = runTest {
        val decisions = createDecisions()
        val screen = launch { decisions.decide(id, ApprovalDecision.Approve) }
        runCurrent()
        screen.cancel()
        advanceTimeBy(1.seconds)
        assertThat(sent).containsExactly(DecideRequest.Approve)
        assertThat(decisions.decide(id, ApprovalDecision.Approve)).isNotEqualTo(DecideOutcome.InFlight)
    }

    @Test
    fun `a session that ends under the request leaves it unclear, and the way free`() = runTest {
        val sessionScope = backgroundScope + Job(backgroundScope.coroutineContext[Job])
        val inFlight = ApprovalsInFlight()
        val outcome = async { createDecisions(inFlight, sessionScope).decide(id, ApprovalDecision.Approve) }
        runCurrent()
        sessionScope.cancel()
        assertThat(outcome.await()).isEqualTo(DecideOutcome.Unclear(null))
        assertThat(inFlight.add(id)).isTrue()
    }

    @Test
    fun `a decision that breaks is unclear, and ends neither the session nor the way`() = runTest {
        // Not a supervisor: what its children throw ends it.
        val sessionScope = backgroundScope + Job(backgroundScope.coroutineContext[Job])
        val inFlight = ApprovalsInFlight()
        val decisions = createDecisions(inFlight, sessionScope)
        decideError = IllegalStateException("a bug")
        assertThat(decisions.decide(id, ApprovalDecision.Approve)).isEqualTo(DecideOutcome.Unclear(null))
        assertThat(sessionScope.isActive).isTrue()
        decideError = null
        assertThat(decisions.decide(id, ApprovalDecision.Approve)).isEqualTo(DecideOutcome.Recorded(Delivery.Sent))
    }

    @Test
    fun `an unclear answer is settled by the card, which sends nothing`() = runTest {
        val decisions = createDecisions()
        val mine = me.value
        val blockRequest = Json.parseToJsonElement("""{"kind":"block_sender","target_mxid":"@bob:spiral.md"}""")
        val approved = ApprovalStateResponse.Approved
        val cases = listOf(
            Triple(anApprovalResponse(), ApprovalDecision.Approve, SettledOutcome.StillPending),
            Triple(
                anApprovalResponse(state = approved, decidedBy = mine, delivery = "sent"),
                ApprovalDecision.Approve,
                SettledOutcome.DoneAsDecided(SettledMessage.Sent),
            ),
            Triple(
                anApprovalResponse(state = approved, decidedBy = mine, delivery = "not_sent"),
                ApprovalDecision.Approve,
                SettledOutcome.DoneAsDecided(SettledMessage.NotSent),
            ),
            Triple(anApprovalResponse(state = approved, decidedBy = mine, delivery = "sending"), ApprovalDecision.Approve, SettledOutcome.StillSending),
            // A word newer than this build, or none, says neither.
            Triple(
                anApprovalResponse(state = approved, decidedBy = mine, delivery = "bounced"),
                ApprovalDecision.Approve,
                SettledOutcome.DoneAsDecided(SettledMessage.NotKnown),
            ),
            Triple(anApprovalResponse(state = approved, decidedBy = mine), ApprovalDecision.Approve, SettledOutcome.DoneAsDecided(SettledMessage.NotKnown)),
            Triple(
                anApprovalResponse(state = ApprovalStateResponse.Edited("Mine"), decidedBy = mine, delivery = "not_sent"),
                ApprovalDecision.Edit("Mine"),
                SettledOutcome.DoneAsDecided(SettledMessage.NotSent),
            ),
            // A block has no message.
            Triple(
                anApprovalResponse(state = approved, decidedBy = mine, contextSnapshot = blockRequest),
                ApprovalDecision.Approve,
                SettledOutcome.DoneAsDecided(SettledMessage.NoneToSend),
            ),
            Triple(
                anApprovalResponse(state = ApprovalStateResponse.Edited("Other"), decidedBy = mine, delivery = "sent"),
                ApprovalDecision.Approve,
                SettledOutcome.DoneAsDecided(SettledMessage.Sent),
            ),
            Triple(
                anApprovalResponse(state = ApprovalStateResponse.Edited("Mine"), decidedBy = mine, delivery = "sent"),
                ApprovalDecision.Edit(" Mine "),
                SettledOutcome.DoneAsDecided(SettledMessage.Sent),
            ),
            // Not these words: another device's.
            Triple(
                anApprovalResponse(state = ApprovalStateResponse.Edited("Other"), decidedBy = mine, delivery = "sent"),
                ApprovalDecision.Edit("Mine"),
                SettledOutcome.ClosedOtherwise,
            ),
            Triple(
                anApprovalResponse(state = ApprovalStateResponse.Rejected, decidedBy = mine),
                ApprovalDecision.Reject,
                SettledOutcome.DoneAsDecided(SettledMessage.NoneToSend),
            ),
            Triple(anApprovalResponse(state = ApprovalStateResponse.Rejected, decidedBy = mine), ApprovalDecision.Approve, SettledOutcome.ClosedOtherwise),
            Triple(anApprovalResponse(state = approved, decidedBy = mine), ApprovalDecision.Reject, SettledOutcome.ClosedOtherwise),
            Triple(
                anApprovalResponse(state = approved, decidedBy = "@other:spiral.md", delivery = "sent"),
                ApprovalDecision.Approve,
                SettledOutcome.ClosedOtherwise,
            ),
            Triple(anApprovalResponse(state = ApprovalStateResponse.Expired), ApprovalDecision.Approve, SettledOutcome.ClosedOtherwise),
            Triple(
                anApprovalResponse(state = ApprovalStateResponse.Unknown("snoozed"), decidedBy = mine),
                ApprovalDecision.Approve,
                SettledOutcome.ClosedOtherwise,
            ),
        )
        for ((given, decision, expected) in cases) {
            card = given.asSuccess()
            assertWithMessage("$decision over ${given.state} by ${given.decidedBy}").that(decisions.settle(id, decision, me)).isEqualTo(expected)
        }
        card = httpFailure(404, "/errors/approval-not-found")
        assertThat(decisions.settle(id, ApprovalDecision.Approve, me)).isEqualTo(SettledOutcome.NotFound)
        for (failure in listOf(httpFailure(404), httpFailure(500), networkFailure())) {
            card = failure
            assertThat(decisions.settle(id, ApprovalDecision.Approve, me)).isEqualTo(SettledOutcome.NoAnswer)
        }
        assertThat(sent).isEmpty()
    }

    @Test
    fun `the decide vectors, from the answer to what the card does`() = runTest {
        val vectors = decideVectors()
        val decisions = createDecisions()
        val stays = mutableListOf<Pair<String, AfterAlert>>()
        for (vector in vectors) {
            fun text(key: String) = (vector[key] as? JsonPrimitive)?.content
            val status = checkNotNull(text("http")).toInt()
            answer = if (status == 200) decided(delivery(checkNotNull(text("delivery")))) else httpFailure(status, text("type"))
            val decision = when (text("action")) {
                "approve" -> ApprovalDecision.Approve
                "reject" -> ApprovalDecision.Reject
                "edit" -> ApprovalDecision.Edit("New")
                else -> error("$vector")
            }
            val context = when (text("card")) {
                "generic" -> ApprovalContext.Generic(null)
                "first_contact" -> ApprovalContext.FirstContact("@bob:s")
                "block_request" -> ApprovalContext.BlockRequest("@bob:s", "!r:s", isDirect = true, reason = "R", message = null)
                "unknown" -> ApprovalContext.Unknown("later")
                else -> error("$vector")
            }
            val (ui, ok) = when (val result = DecideCardResult.of(context, decision, decisions.decide(id, decision), wasUnclear = false)) {
                is DecideCardResult.Alert -> "alert:${result.alert.titleKey ?: "generic"}" to when (result.then) {
                    AfterAlert.Close -> "close"
                    // The vectors say "stay" for both; which it is decides whether the buttons are live before a read.
                    AfterAlert.ReadAgain, AfterAlert.Stay -> "stay".also { stays += "$status ${text("type")}" to result.then }
                    AfterAlert.Retry -> "retry"
                }
                DecideCardResult.Close -> "close" to null
                DecideCardResult.StayBlocked -> "stay_blocked" to null
                DecideCardResult.Nothing, DecideCardResult.ReadAgain -> error("$vector")
            }
            assertWithMessage("ui of $vector").that(ui).isEqualTo(text("ui"))
            assertWithMessage("ok of $vector").that(ok).isEqualTo(text("ok"))
        }
        assertThat(vectors).hasSize(13)
        assertThat(stays).containsExactly(
            "500 null" to AfterAlert.ReadAgain,
            "409 /errors/agent-paused" to AfterAlert.Stay,
            "404 /errors/not-found" to AfterAlert.Stay,
        ).inOrder()
    }

    @Test
    fun `the card's own tap is never called closed by an earlier one of its own`() {
        val context = ApprovalContext.Generic(null)
        fun result(outcome: DecideOutcome, wasUnclear: Boolean = false, decision: ApprovalDecision = ApprovalDecision.Approve) =
            DecideCardResult.of(context, decision, outcome, wasUnclear)
        assertThat(result(DecideOutcome.AlreadyDecided, wasUnclear = true)).isEqualTo(DecideCardResult.ReadAgain)
        assertThat(result(DecideOutcome.InFlight)).isEqualTo(DecideCardResult.Nothing)
        // Not a block request, so a 500 says nothing.
        assertThat(result(DecideOutcome.Unclear(500))).isEqualTo(DecideCardResult.Alert(ApprovalAlert.Generic, AfterAlert.ReadAgain))
        assertThat(result(DecideOutcome.Unclear(null))).isEqualTo(DecideCardResult.Alert(ApprovalAlert.Generic, AfterAlert.ReadAgain))
        assertThat(result(DecideOutcome.NotActed(null))).isEqualTo(DecideCardResult.Alert(ApprovalAlert.Generic, AfterAlert.Stay))
        assertThat(result(DecideOutcome.Recorded(Delivery.Unknown("x")))).isEqualTo(DecideCardResult.Close)
    }

    private fun decided(delivery: DeliveryResponse) = DecideResponse(anApprovalResponse(), delivery).asSuccess()

    private fun delivery(kind: String): DeliveryResponse = when (kind) {
        "sent" -> DeliveryResponse.Sent("\$e")
        "not_sent" -> DeliveryResponse.NotSent
        "send_failed" -> DeliveryResponse.SendFailed("reason")
        "deferred" -> DeliveryResponse.Deferred("x")
        "applied" -> DeliveryResponse.Applied
        else -> error(kind)
    }

    private fun decideVectors(): List<JsonObject> {
        val bytes = checkNotNull(javaClass.getResourceAsStream("/vectors/decide.json")).use { it.readBytes() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertThat(hash).isEqualTo("9af1b96f35ed76ab365ef5664e3dd56347fe04e21bfb84bcca7a44ffd3ab91e9")
        return (Json.parseToJsonElement(bytes.decodeToString()) as JsonArray).map { it as JsonObject }
    }

    private fun TestScope.createDecisions(
        inFlight: ApprovalsInFlight = ApprovalsInFlight(),
        sessionScope: CoroutineScope = backgroundScope,
    ) = DefaultApprovalDecisions(
        client = FakeAgentPlatformClient(
            approvals = FakeApprovalsApi(
                fetchApprovalResult = { card },
                decideResult = { _, request ->
                    sent += request
                    decideError?.let { throw it }
                    answer
                },
            )
        ),
        inFlight = inFlight,
        sessionCoroutineScope = sessionScope,
    )
}
