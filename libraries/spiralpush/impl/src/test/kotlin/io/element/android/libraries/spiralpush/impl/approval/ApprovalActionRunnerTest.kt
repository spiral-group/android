/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.Delivery
import io.element.android.libraries.agents.api.SettledMessage
import io.element.android.libraries.agents.api.SettledOutcome
import io.element.android.libraries.agents.test.FakeApprovalDecisions
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralpush.api.NotificationDecision
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The run and the report (W5 § 11.4 both steps, § 16 item 4; AD49). */
class ApprovalActionRunnerTest {
    private val store = aStore()
    private val shade = RecordingShade()
    private var now = 0L
    private val decided = mutableListOf<ApprovalDecision>()
    private val settled = mutableListOf<ApprovalDecision>()
    private var hasClient = true
    private var clientsAsked = 0
    private var onClient: suspend () -> Unit = {}
    private val enqueued = mutableListOf<String>()
    private var isDeciding = false
    private val decidingAnswers = ArrayDeque<Boolean>()
    private var onEnqueue: suspend () -> Unit = {}
    private val sessionStore = InMemorySessionStore(initialList = listOf(aSessionData(sessionId = ALICE.value)))

    private fun runner(
        decide: (ApprovalDecision) -> DecideOutcome = { error("no request expected") },
        settle: () -> SettledOutcome = { error("no read expected") },
    ) = DefaultApprovalActionRunner(
        store = store,
        shade = shade,
        work = { _, id ->
            enqueued += id
            onEnqueue()
        },
        deciding = { decidingAnswers.removeFirstOrNull() ?: isDeciding },
        sessionStore = sessionStore,
        clients = {
            clientsAsked++
            onClient()
            FakeApprovalDecisions(
                decideResult = { _, decision ->
                    decided += decision
                    decide(decision)
                },
                settleResult = { _, decision, me ->
                    assertThat(me).isEqualTo(ALICE)
                    settled += decision
                    settle()
                },
            ).takeIf { hasClient }
        },
        systemClock = { now },
    )

    private suspend fun tapped(
        decision: NotificationDecision = NotificationDecision.Approve,
        state: ApprovalActionEntry.State = ApprovalActionEntry.State.Waiting,
    ) {
        store.putUnlessSending(anEntry(decision = decision))
        if (state == ApprovalActionEntry.State.Sending) store.markSending(ALICE, CARD)
    }

    private suspend fun runOnce(outcome: DecideOutcome, settle: () -> SettledOutcome = { error("no read expected") }) {
        tapped()
        runner(decide = { outcome }, settle = settle).run(ALICE, CARD)
    }

    @Test
    fun `a recorded decision is said nothing of, and the card's last answer goes`() = runTest {
        runOnce(DecideOutcome.Recorded(Delivery.Sent))
        assertThat(decided).containsExactly(ApprovalDecision.Approve)
        assertThat(shade.notices).isEmpty()
        assertThat(shade.cleared).containsExactly(CARD)
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a Reject sends a Reject`() = runTest {
        tapped(NotificationDecision.Reject)
        runner(decide = { DecideOutcome.Recorded(Delivery.NotSent) }).run(ALICE, CARD)
        assertThat(decided).containsExactly(ApprovalDecision.Reject)
    }

    @Test
    fun `each final answer is said once and the tap goes`() = runTest {
        val table = listOf(
            DecideOutcome.Recorded(Delivery.SendFailed) to ApprovalNotice.SendFailed,
            DecideOutcome.TargetBlocked to ApprovalNotice.TargetBlocked,
            DecideOutcome.AgentPaused to ApprovalNotice.AgentPaused,
            DecideOutcome.NotFound to ApprovalNotice.NotFound,
            DecideOutcome.Unauthorized to ApprovalNotice.AuthRequired,
            DecideOutcome.Refused(400) to ApprovalNotice.Failed,
            DecideOutcome.Refused(403) to ApprovalNotice.Failed,
            DecideOutcome.Refused(422) to ApprovalNotice.Failed,
            DecideOutcome.NotActed(429) to ApprovalNotice.Failed,
            DecideOutcome.NotActed(404) to ApprovalNotice.Failed,
            DecideOutcome.NotActed(null) to ApprovalNotice.Failed,
        )
        for ((outcome, notice) in table) {
            shade.notices.clear()
            decided.clear()
            runOnce(outcome)
            assertThat(decided).hasSize(1)
            assertThat(shade.notices).containsExactly(CARD to notice)
            // AD49: nothing is kept to send later
            assertThat(store.all()).isEmpty()
        }
    }

    @Test
    fun `an unclear answer reads the card once and never sends again`() = runTest {
        val table = listOf(
            SettledOutcome.StillPending to ApprovalNotice.Failed,
            SettledOutcome.DoneAsDecided(SettledMessage.NotSent) to ApprovalNotice.SendFailed,
            SettledOutcome.ClosedOtherwise to ApprovalNotice.Closed,
            SettledOutcome.NotFound to ApprovalNotice.NotFound,
            SettledOutcome.NoAnswer to ApprovalNotice.Unconfirmed,
        )
        for (unclear in listOf(DecideOutcome.Unclear(500), DecideOutcome.Unclear(504), DecideOutcome.Unclear(null))) {
            for ((outcome, notice) in table) {
                shade.notices.clear()
                decided.clear()
                settled.clear()
                runOnce(unclear) { outcome }
                assertThat(decided).hasSize(1)
                assertThat(settled).containsExactly(ApprovalDecision.Approve)
                assertThat(shade.notices).containsExactly(CARD to notice)
                assertThat(store.all()).isEmpty()
            }
        }
    }

    @Test
    fun `a 500 after a recorded decision is not called closed`() = runTest {
        for (message in listOf(SettledMessage.Sent, SettledMessage.NoneToSend, SettledMessage.NotKnown)) {
            shade.cleared.clear()
            runOnce(DecideOutcome.Unclear(500)) { SettledOutcome.DoneAsDecided(message) }
            assertThat(shade.notices).isEmpty()
            assertThat(shade.cleared).containsExactly(CARD)
            assertThat(store.all()).isEmpty()
        }
    }

    @Test
    fun `a 409 that is this very decision says nothing`() = runTest {
        runOnce(DecideOutcome.AlreadyDecided) { SettledOutcome.DoneAsDecided(SettledMessage.Sent) }
        assertThat(settled).containsExactly(ApprovalDecision.Approve)
        assertThat(shade.notices).isEmpty()
    }

    @Test
    fun `a 409 decided otherwise says closed`() = runTest {
        runOnce(DecideOutcome.AlreadyDecided) { SettledOutcome.ClosedOtherwise }
        assertThat(shade.notices).containsExactly(CARD to ApprovalNotice.Closed)
    }

    @Test
    fun `a decision still on its way is kept, silently, for the next foreground`() = runTest {
        runOnce(DecideOutcome.Unclear(504)) { SettledOutcome.StillSending }
        assertThat(shade.notices).isEmpty()
        assertThat(store.get(ALICE, CARD)?.state).isEqualTo(ApprovalActionEntry.State.Sending)
    }

    @Test
    fun `a run that finds its tap sending, killed during its request, reads the card before anything and posts nothing`() = runTest {
        tapped(state = ApprovalActionEntry.State.Sending)
        runner(settle = { SettledOutcome.StillPending }).run(ALICE, CARD)
        assertThat(decided).isEmpty()
        assertThat(settled).containsExactly(ApprovalDecision.Approve)
        assertThat(shade.notices).containsExactly(CARD to ApprovalNotice.Failed)
    }

    @Test
    fun `a run with no tap left sends nothing`() = runTest {
        runner().run(ALICE, CARD)
        assertThat(decided).isEmpty()
        assertThat(shade.notices).isEmpty()
    }

    @Test
    fun `a run later than ten minutes after its tap sends nothing and says so`() = runTest {
        tapped()
        now = 10.minutes.inWholeMilliseconds + 1
        runner().run(ALICE, CARD)
        assertThat(decided).isEmpty()
        assertThat(shade.notices).containsExactly(CARD to ApprovalNotice.Failed)
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `no client for the account in time sends nothing and says so`() = runTest {
        tapped()
        hasClient = false
        runner().run(ALICE, CARD)
        assertThat(shade.notices).containsExactly(CARD to ApprovalNotice.Failed)
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a tap the card decided before the run sends nothing`() = runTest {
        tapped()
        store.dropWaiting(ALICE, CARD)
        runner().run(ALICE, CARD)
        assertThat(decided).isEmpty()
    }

    @Test
    fun `another decision of the card on its way in the process says for itself`() = runTest {
        runOnce(DecideOutcome.InFlight)
        assertThat(shade.notices).isEmpty()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a newer tap that came as the run ended is run after it, with its own decision`() = runTest {
        tapped()
        // Its run was asked for while this one still ran, so KEEP gave it none of its own
        shade.afterClear = {
            shade.afterClear = null
            runBlocking { store.putUnlessSending(anEntry(tapId = "t2", decision = NotificationDecision.Reject)) }
        }
        runner(decide = { DecideOutcome.Recorded(Delivery.Sent) }).run(ALICE, CARD)
        assertThat(decided).containsExactly(ApprovalDecision.Approve, ApprovalDecision.Reject).inOrder()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `the report reads each unanswered tap once and sends nothing`() = runTest {
        tapped(state = ApprovalActionEntry.State.Sending)
        store.putUnlessSending(anEntry(approvalId = "waiting"))
        runner(settle = { SettledOutcome.ClosedOtherwise }).report()
        assertThat(decided).isEmpty()
        assertThat(settled).containsExactly(ApprovalDecision.Approve)
        assertThat(shade.notices).containsExactly(CARD to ApprovalNotice.Closed)
        // Waiting taps are their run's
        assertThat(store.all().map { it.approvalId }).containsExactly("waiting")
    }

    @Test
    fun `the report keeps one it can't read, or still sending, for a day, silently`() = runTest {
        for (outcome in listOf(SettledOutcome.NoAnswer, SettledOutcome.StillSending)) {
            store.removeSession(ALICE)
            now = 0L
            tapped(state = ApprovalActionEntry.State.Sending)
            now = 23.hours.inWholeMilliseconds
            runner(settle = { outcome }).report()
            assertThat(shade.notices).isEmpty()
            assertThat(store.get(ALICE, CARD)).isNotNull()
            now = 24.hours.inWholeMilliseconds + 1
            runner(settle = { outcome }).report()
            assertThat(shade.notices).isEmpty()
            assertThat(store.get(ALICE, CARD)).isNull()
        }
    }

    @Test
    fun `the report runs again a waiting tap no run holds, and says failed of one past the run's limit`() = runTest {
        // The process died between the write and the enqueue, or the enqueue failed: the tap waits with no run
        store.putUnlessSending(anEntry(approvalId = "young", tappedAt = 0))
        store.putUnlessSending(anEntry(approvalId = "old", tappedAt = -RUN_LIMIT_PLUS_ONE))
        runner().report()
        assertThat(enqueued).containsExactly("young")
        assertThat(shade.notices).containsExactly("old" to ApprovalNotice.Failed)
        assertThat(store.all().map { it.approvalId }).containsExactly("young")
        assertThat(decided).isEmpty()
    }

    @Test
    fun `a tap the card or a run holds is left to them`() = runTest {
        tapped(state = ApprovalActionEntry.State.Sending)
        val runner = runner(settle = { SettledOutcome.ClosedOtherwise })
        onClient = {
            // While the run holds the card, neither the report nor the card's settle touches it
            assertThat(runner.running.value).contains(claimKey(ALICE, CARD))
            onClient = {}
            runner.reportOne(ALICE, CARD)
            runner.report()
        }
        runner.run(ALICE, CARD)
        assertThat(settled).containsExactly(ApprovalDecision.Approve)
        assertThat(shade.notices).containsExactly(CARD to ApprovalNotice.Closed)
        assertThat(runner.running.value).isEmpty()
    }

    @Test
    fun `a request of the card still on its way in the session's scope is waited for, never answered failed`() = runTest {
        // Its run was stopped mid-request: the read would find the card as before it, pending
        tapped(state = ApprovalActionEntry.State.Sending)
        isDeciding = true
        runner(settle = { SettledOutcome.StillPending }).run(ALICE, CARD)
        assertThat(settled).isEmpty()
        assertThat(shade.notices).isEmpty()
        assertThat(store.get(ALICE, CARD)?.state).isEqualTo(ApprovalActionEntry.State.Sending)

        // Its answer came: the card is read then
        isDeciding = false
        runner(settle = { SettledOutcome.DoneAsDecided(SettledMessage.Sent) }).report()
        assertThat(settled).containsExactly(ApprovalDecision.Approve)
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `an account gone during the request is told nothing and its tap goes`() = runTest {
        tapped()
        runner(decide = {
            runBlocking { sessionStore.removeSession(ALICE.value) }
            DecideOutcome.Unclear(null)
        }, settle = { SettledOutcome.NoAnswer }).run(ALICE, CARD)
        assertThat(shade.notices).isEmpty()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a tap written just after its account's sign-out is run to nothing and told nothing`() = runTest {
        sessionStore.removeSession(ALICE.value)
        tapped()
        hasClient = false
        runner().run(ALICE, CARD)
        assertThat(shade.notices).isEmpty()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a newer tap written while the client was awaited survives the older tap's end, and is sent`() = runTest {
        tapped(NotificationDecision.Approve)
        onClient = {
            onClient = {}
            store.putUnlessSending(anEntry(tapId = "newer", decision = NotificationDecision.Reject))
            hasClient = false
        }
        // The first look finds no client: the older tap fails; the newer one is run with a client
        val runner = runner(decide = { DecideOutcome.Recorded(Delivery.NotSent) })
        shade.afterPost = { hasClient = true }
        runner.run(ALICE, CARD)
        assertThat(decided).containsExactly(ApprovalDecision.Reject)
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `the report asks a young waiting tap's run again without holding the card, so that run is not turned away`() = runTest {
        tapped()
        lateinit var runner: DefaultApprovalActionRunner
        runner = runner(decide = { DecideOutcome.Recorded(Delivery.Sent) })
        // The work starts at once, while the report is still in its enqueue
        onEnqueue = {
            onEnqueue = {}
            runner.run(ALICE, CARD)
        }
        runner.report()
        assertThat(enqueued).containsExactly(CARD)
        assertThat(decided).containsExactly(ApprovalDecision.Approve)
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a waiting tap of an account gone is never run again, and goes without a word`() = runTest {
        tapped()
        sessionStore.removeSession(ALICE.value)
        runner().report()
        assertThat(enqueued).isEmpty()
        assertThat(shade.notices).isEmpty()
        assertThat(store.all()).isEmpty()
    }

    @Test
    fun `a request on its way that answers within the wait is followed by the card's read`() = runTest {
        tapped(state = ApprovalActionEntry.State.Sending)
        // Deciding for the first three looks, a second and a half, then done
        decidingAnswers.addAll(listOf(true, true, true))
        runner(settle = { SettledOutcome.DoneAsDecided(SettledMessage.Sent) }).run(ALICE, CARD)
        assertThat(settled).containsExactly(ApprovalDecision.Approve)
        assertThat(shade.notices).isEmpty()
        assertThat(store.all()).isEmpty()
    }
}

private val RUN_LIMIT_PLUS_ONE = DefaultApprovalActionRunner.RUN_AGE_LIMIT.inWholeMilliseconds + 1
