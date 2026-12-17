/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralaccount.test.FakePendingAccountDeletions
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.SignInMethodsResponse
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A16-5, a process death while `DELETE /me` was away: the mark is settled while the session runs, never left behind. */
class PendingDeletionCheckTest {
    private val alive = AgentPlatformResult.Success(SignInMethodsResponse(apple = false, appleAvailable = false, phrase = true))

    @Test
    fun `credentials that still work mean the deletion didn't happen - the mark goes, the session stays`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        aCheck(pending) { alive }.run()
        assertThat(pending.pending).isEmpty()
    }

    @Test
    fun `an offline start asks again, less and less often, and clears the mark once online`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        var asked = 0
        val answers = listOf(
            AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false)),
            AgentPlatformResult.Failure(AgentPlatformError.Http(401)),
            alive,
        )
        val run = backgroundScope.launch { aCheck(pending) { answers[asked++] }.run() }
        // Each answer comes 1 ms after its question (the fake's simulated work)
        advanceTimeBy(2.milliseconds)
        assertThat(asked).isEqualTo(1)
        advanceTimeBy(PENDING_CHECK_FIRST_WAIT + 1.milliseconds)
        assertThat(asked).isEqualTo(2)
        // Twice as long the second time
        advanceTimeBy(PENDING_CHECK_FIRST_WAIT * 2 - 3.milliseconds)
        assertThat(asked).isEqualTo(2)
        advanceTimeBy(4.milliseconds)
        assertThat(asked).isEqualTo(3)
        runCurrent()
        // So a later, ordinary end of the session (a device removed elsewhere) shows Element's signed-out page, not the deletion's
        assertThat(pending.pending).isEmpty()
        assertThat(run.isCompleted).isTrue()
    }

    @Test
    fun `a check started for an old mark leaves the mark of a deletion that started meanwhile`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        var asked = 0
        val run = backgroundScope.launch {
            aCheck(pending) {
                asked++
                if (asked == 1) {
                    AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
                } else {
                    alive
                }
            }.run()
        }
        advanceTimeBy(2.milliseconds)
        // The person deletes the account: the steps clear the old mark, the deletion marks anew, its request is away
        pending.clear(A_SESSION_ID.value)
        val live = pending.mark(A_SESSION_ID.value)
        advanceTimeBy(PENDING_CHECK_FIRST_WAIT * 2)
        runCurrent()
        // The old check stopped at its mark's end: it asked nothing more and cleared nothing of the live deletion
        assertThat(asked).isEqualTo(1)
        assertThat(pending.marks).containsExactly(A_SESSION_ID.value, live)
        assertThat(run.isCompleted).isTrue()
    }

    @Test
    fun `the wait grows to 5 minutes and no more, and the check ends with the session`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        val times = mutableListOf<Long>()
        val run = backgroundScope.launch {
            aCheck(pending) {
                times += testScheduler.currentTime
                AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
            }.run()
        }
        advanceTimeBy(PENDING_CHECK_MAX_WAIT * 4)
        val waits = times.zipWithNext { a, b -> b - a - 1 }
        assertThat(waits.take(7)).containsExactly(5_000L, 10_000L, 20_000L, 40_000L, 80_000L, 160_000L, 300_000L).inOrder()
        assertThat(waits.drop(6).distinct()).containsExactly(300_000L)

        // The session ends: its tasks are cancelled, and nothing more is asked
        run.cancel()
        val count = times.size
        advanceTimeBy(PENDING_CHECK_MAX_WAIT * 2)
        assertThat(times).hasSize(count)
        assertThat(pending.pending).containsExactly(A_SESSION_ID.value)
    }

    @Test
    fun `without a mark nothing is asked`() = runTest {
        val pending = FakePendingAccountDeletions()
        // FakeMeApi fails any call that wasn't given an answer
        PendingDeletionCheck(
            pendingDeletions = pending,
            matrixClient = FakeMatrixClient(),
            client = FakeAgentPlatformClient(me = FakeMeApi()),
            memory = PendingDeletionCheckMemory(),
            timeSource = testScheduler.timeSource,
        ).run()
        assertThat(pending.events).isEmpty()
    }

    @Test
    fun `a sign-out the person asked for clears a stale mark`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        ClearStaleDeletionMark(pending, FakeMatrixClient()).run()
        assertThat(pending.pending).isEmpty()
    }

    // Hardening 5: the session graph, and the check in it, is made anew with every recreated activity (a font size change)
    @Test
    fun `a new session graph over the same client goes on with the waits instead of asking again at once`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        val times = mutableListOf<Long>()
        val offline = {
            times += testScheduler.currentTime
            AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
        }
        val client = FakeMatrixClient()
        val memory = PendingDeletionCheckMemory()
        val first = backgroundScope.launch { aCheck(pending, client, memory, offline).run() }
        advanceTimeBy(2.seconds)
        first.cancel()
        // Recreated 2 s after the first question: the next is still due 5 s after it, not now
        backgroundScope.launch { aCheck(pending, client, memory, offline).run() }
        advanceTimeBy(1.seconds)
        assertThat(times).hasSize(1)
        advanceTimeBy(PENDING_CHECK_FIRST_WAIT)
        assertThat(times).hasSize(2)
        // And the wait after it is the doubled one
        advanceTimeBy(PENDING_CHECK_FIRST_WAIT * 2 - 4.seconds)
        assertThat(times).hasSize(2)
        advanceTimeBy(2.seconds)
        assertThat(times).hasSize(3)
        assertThat(times.zipWithNext { a, b -> b - a - 1 }).containsExactly(5_000L, 10_000L).inOrder()
    }

    @Test
    fun `a new client, a launch, asks at once`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        var asked = 0
        val offline = {
            asked++
            AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
        }
        val memory = PendingDeletionCheckMemory()
        val first = backgroundScope.launch { aCheck(pending, FakeMatrixClient(), memory, offline).run() }
        advanceTimeBy(2.seconds)
        first.cancel()
        backgroundScope.launch { aCheck(pending, FakeMatrixClient(), memory, offline).run() }
        advanceTimeBy(2.milliseconds)
        assertThat(asked).isEqualTo(2)
    }

    // The old graph's check is cancelled with its node, which may come after the new graph's starts
    @Test
    fun `two graphs over the same client, the old one not yet cancelled, ask as one`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        var asked = 0
        val offline = {
            asked++
            AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
        }
        val client = FakeMatrixClient()
        val memory = PendingDeletionCheckMemory()
        backgroundScope.launch { aCheck(pending, client, memory, offline).run() }
        advanceTimeBy(1.seconds)
        backgroundScope.launch { aCheck(pending, client, memory, offline).run() }
        advanceTimeBy(1.seconds)
        assertThat(asked).isEqualTo(1)
        // The second question goes 5 s after the first, once, not once per graph
        advanceTimeBy(PENDING_CHECK_FIRST_WAIT)
        assertThat(asked).isEqualTo(2)
    }

    // Hardening 6b: the client's lock was held through the wait of up to 5 minutes, so a second live graph's check parked on it silently
    @Test
    fun `a wait holds no lock - two live graphs' checks wait side by side, and each question goes once, by whichever is left`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        var asked = 0
        val offline = {
            asked++
            AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
        }
        val client = FakeMatrixClient()
        val memory = PendingDeletionCheckMemory()
        val first = backgroundScope.launch { aCheck(pending, client, memory, offline).run() }
        advanceTimeBy(1.seconds)
        backgroundScope.launch { aCheck(pending, client, memory, offline).run() }
        advanceTimeBy(1.seconds)
        assertThat(memory.of(client).running.isLocked).isFalse()
        assertThat(asked).isEqualTo(1)

        advanceTimeBy(PENDING_CHECK_FIRST_WAIT)
        assertThat(asked).isEqualTo(2)
        assertThat(memory.of(client).running.isLocked).isFalse()
        // The first graph's check goes; the other asks the next question when it is due
        first.cancel()
        advanceTimeBy(PENDING_CHECK_FIRST_WAIT * 2)
        assertThat(asked).isEqualTo(3)
    }

    // Hardening 6b review: the claim moved the schedule before the question, so a question cancelled by a recreation made the next
    // graph wait out the doubled wait instead of asking at once
    @Test
    fun `a question cancelled on its way, by a graph made anew, is asked at once by the next graph's check`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        var asked = 0
        val offline = {
            asked++
            AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
        }
        val client = FakeMatrixClient()
        val memory = PendingDeletionCheckMemory()
        val first = backgroundScope.launch { aCheck(pending, client, memory, offline).run() }
        // The question is out, its answer not back
        runCurrent()
        first.cancel()
        runCurrent()
        backgroundScope.launch { aCheck(pending, client, memory, offline).run() }
        advanceTimeBy(2.milliseconds)
        assertThat(asked).isEqualTo(1)
    }

    private fun TestScope.aCheck(
        pending: FakePendingAccountDeletions,
        client: FakeMatrixClient = FakeMatrixClient(),
        memory: PendingDeletionCheckMemory = PendingDeletionCheckMemory(),
        answer: () -> AgentPlatformResult<SignInMethodsResponse>,
    ) = PendingDeletionCheck(pending, client, FakeAgentPlatformClient(me = FakeMeApi(getSignInMethodsResult = answer)), memory, testScheduler.timeSource)
}
