/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.workmanager.api.WorkManagerRequestType
import io.element.android.libraries.workmanager.api.WorkManagerWorkerType
import io.element.android.libraries.workmanager.api.workManagerTag
import io.element.android.libraries.workmanager.test.FakeWorkManagerScheduler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OwedEndsWorkTest {
    private val said = mutableListOf<Any>()
    private val sessions = InMemorySessionStore(
        initialList = listOf(aSessionData(sessionId = A_SESSION_ID.value), aSessionData(sessionId = A_SESSION_ID_2.value))
    )
    private val work = DefaultOwedEndsWork(
        scheduler = FakeWorkManagerScheduler(
            submitLambda = { said += it },
            cancelLambda = { sessionId, type ->
                assertThat(type).isEqualTo(WorkManagerRequestType.SPIRAL_OWED_END)
                said += "cancel $sessionId"
            },
        ),
        sessionStore = sessions,
        clock = CallClock { NOW },
    )

    private fun job(delayMs: Long, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) = OwedEndsRequestBuilder(A_SESSION_ID, delayMs, policy)

    @Test
    fun `an account's job follows Rust's next time, and goes when nothing is owed`() = runTest {
        // Nothing owed at the start is nothing to take away
        work.set(A_SESSION_ID, null)
        assertThat(said).isEmpty()
        work.set(A_SESSION_ID, NOW + 5_000)
        work.set(A_SESSION_ID, NOW + 5_000)
        work.set(A_SESSION_ID_2, NOW - 1)
        work.set(A_SESSION_ID, NOW + 60_000)
        work.set(A_SESSION_ID, null)
        work.set(A_SESSION_ID, null)
        assertThat(said).containsExactly(
            job(5_000),
            OwedEndsRequestBuilder(A_SESSION_ID_2, 0, ExistingWorkPolicy.REPLACE),
            job(60_000),
            "cancel $A_SESSION_ID",
        ).inOrder()
    }

    /** WorkManager stops a job that is replaced: one that runs is followed by the next, never by itself. */
    @Test
    fun `while the job runs nothing replaces it, and what is owed then is set after it`() = runTest {
        work.running(A_SESSION_ID) {
            work.set(A_SESSION_ID, NOW + 120_000)
            work.set(A_SESSION_ID, NOW + 15_000)
            assertThat(said).isEmpty()
        }
        assertThat(said).containsExactly(job(15_000, ExistingWorkPolicy.APPEND_OR_REPLACE))
        said.clear()
        work.running(A_SESSION_ID) { work.set(A_SESSION_ID, null) }
        // Nothing is owed: it ends, and none follows
        assertThat(said).isEmpty()
        // One that WorkManager stopped, for want of a network, is put back by it
        val stopped = launch {
            work.running(A_SESSION_ID) {
                work.set(A_SESSION_ID, NOW + 5_000)
                CompletableDeferred<Unit>().await()
            }
        }
        runCurrent()
        stopped.cancelAndJoin()
        assertThat(said).containsExactly(job(5_000))
    }

    /** Nobody sets anything for a signed-out account any more, so its last time would be followed for ever. */
    @Test
    fun `a sign-out leaves no job, whether one ran then or runs after it`() = runTest {
        val running = launch {
            work.running(A_SESSION_ID) {
                work.set(A_SESSION_ID, NOW + 5_000)
                CompletableDeferred<Unit>().await()
            }
        }
        runCurrent()
        // The scheduler stops the account's work once its session is gone
        sessions.removeSession(A_SESSION_ID.value)
        running.cancelAndJoin()
        assertThat(said).isEmpty()

        // One that was set before the sign-out and came through it all the same
        work.set(A_SESSION_ID_2, NOW + 5_000)
        said.clear()
        sessions.removeSession(A_SESSION_ID_2.value)
        repeat(2) { assertThat(work.running<Unit>(A_SESSION_ID_2) { error("nothing to do for it") }).isNull() }
        assertThat(said).isEmpty()
    }

    @Test
    fun `the request waits for a network and Rust's time, alone for its account, and goes with it`() = runTest {
        val request = job(5_000).build().getOrThrow().single()
        assertThat(request.type).isEqualTo(WorkManagerWorkerType.Unique("spiral_owed_end-$A_SESSION_ID", ExistingWorkPolicy.REPLACE))
        val spec = request.request.workSpec
        assertThat(spec.constraints.requiredNetworkType).isEqualTo(NetworkType.CONNECTED)
        assertThat(spec.initialDelay).isEqualTo(5_000)
        assertThat(spec.input.getString(OwedEndsWorker.SESSION_ID)).isEqualTo(A_SESSION_ID.value)
        assertThat(request.request.tags).contains(workManagerTag(A_SESSION_ID, WorkManagerRequestType.SPIRAL_OWED_END))
    }

    @Test
    fun `the job opens the account and has it look, and one signed out opens nothing`() = runTest {
        val client = FakeMatrixClient()
        val opened = mutableListOf<MatrixClient>()
        val ends = FakeOwedEnds()
        val accounts = AccountsOwedEnds {
            opened += it
            ends
        }
        suspend fun run(result: Result<MatrixClient>) = runOwedEnds(A_SESSION_ID, work, FakeMatrixClientProvider(getClient = { result }), accounts)

        assertThat(run(Result.success(client))).isTrue()
        assertThat(opened).containsExactly(client)
        assertThat(ends.asked).containsExactly("look")
        assertThat(run(Result.failure(IllegalStateException()))).isFalse()
        sessions.removeSession(A_SESSION_ID.value)
        assertThat(run(Result.success(client))).isTrue()
        assertThat(ends.asked).hasSize(1)
    }

    private companion object {
        const val NOW = 1_000_000L
    }
}
