/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import com.google.common.truth.Truth.assertThat
import io.element.android.features.logout.api.BeforeSignOutSteps
import io.element.android.features.spiralaccount.api.PendingAccountDeletions
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.DeleteMeResponse
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.api.model.SignInMethodsResponse
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.api.spiral.AccountEnd
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Invariants 1 and 2 of A16-5 and the review's rule: the session ends only when the server confirmed (any 2xx), or when this deletion already
 * killed the account's credentials; every other outcome keeps the working session and says why. One request per confirmation.
 */
class AccountDeletionTest {
    private val events = mutableListOf<String>()
    private val steps = object : BeforeSignOutSteps {
        override suspend fun runAll() {
            events += "steps"
        }

        override fun onSignOutRefused() {
            events += "steps undone"
        }
    }
    private val matrixClient = FakeMatrixClient(sessionId = A_USER_ID).apply { logoutAfterLambda = { events += "session ended: $it" } }
    private val pending = object : PendingAccountDeletions {
        val marks = mutableMapOf<String, String>()
        val held get() = marks.keys

        override suspend fun pendingMark(userId: String) = marks[userId]

        override suspend fun mark(userId: String): String {
            events += "marked"
            return "the mark".also { marks[userId] = it }
        }

        override suspend fun clear(userId: String) = error("a deletion clears only its own mark")

        override suspend fun clearMark(userId: String, mark: String) {
            events += "mark cleared"
            if (marks[userId] == mark) marks -= userId
        }
    }

    /** Whether the account's token still works, asked after a failure. */
    private var credentials: () -> AgentPlatformResult<SignInMethodsResponse> = { alive() }

    @Test
    fun `the deletion is marked, asked of the server, and confirmed before the session goes`() = runTest {
        val deletion = aDeletion { success() }

        assertThat(deletion.start()).isTrue()
        advanceUntilIdle()

        assertThat(events).containsExactly("steps", "marked", "DELETE /me", "session ended: Confirmed", "mark cleared").inOrder()
        assertThat(deletion.progress.value).isEqualTo(AccountDeletion.Progress.Running)
    }

    @Test
    fun `a 2xx this build can't read (an unknown or missing counter) is the server's confirmation`() = runTest {
        val deletion = aDeletion { AgentPlatformResult.Failure(AgentPlatformError.Decoding("MissingFieldException")) }

        deletion.start()
        advanceUntilIdle()

        assertThat(events).containsExactly("steps", "marked", "DELETE /me", "session ended: Confirmed", "mark cleared").inOrder()
    }

    @Test
    fun `a 404, which the platform no longer answers, is a refusal that keeps the session`() = runTest {
        for (notFound in listOf(
            AgentPlatformError.Http(404),
            AgentPlatformError.Http(404, ProblemDetails(type = "/errors/not-found", title = "Not Found", status = 404)),
        )) {
            events.clear()
            val deletion = aDeletion { AgentPlatformResult.Failure(notFound) }

            deletion.start()
            advanceUntilIdle()

            assertThat(events).containsExactly("steps", "marked", "DELETE /me", "credentials asked", "steps undone", "mark cleared").inOrder()
            assertThat(deletion.progress.value).isEqualTo(AccountDeletion.Progress.Failed(DeletionFailure.Refused))
            assertThat(pending.held).isEmpty()
        }
    }

    @Test
    fun `a refusal or a lost answer, with the credentials still working, keeps the session and says which`() = runTest {
        for ((refusal, failure) in listOf(
            AgentPlatformError.Http(503) to DeletionFailure.Refused,
            AgentPlatformError.Http(500) to DeletionFailure.Refused,
            AgentPlatformError.Http(401) to DeletionFailure.Refused,
            AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false) to DeletionFailure.Offline,
            AgentPlatformError.Network("SocketTimeoutException", mayHaveBeenSent = true) to DeletionFailure.Refused,
        )) {
            events.clear()
            val deletion = aDeletion { AgentPlatformResult.Failure(refusal) }

            deletion.start()
            advanceUntilIdle()

            // A request that never left the phone ended nothing: no check, the error at once
            val checked = refusal !is AgentPlatformError.Network || refusal.mayHaveBeenSent
            assertThat(events).containsExactlyElementsIn(
                listOfNotNull("steps", "marked", "DELETE /me", "credentials asked".takeIf { checked }, "steps undone", "mark cleared")
            ).inOrder()
            assertThat(deletion.progress.value).isEqualTo(AccountDeletion.Progress.Failed(failure))
        }
    }

    @Test
    fun `a failure after the account's credentials died with it ends the session as a deletion, and keeps the mark for its page`() = runTest {
        // The SDK reported the dead refresh token, while the request was away or while the check made it refresh
        matrixClient.hasHeldAuthError = { true }
        for (lost in listOf(
            AgentPlatformError.Http(500),
            AgentPlatformError.Network("SocketTimeoutException", mayHaveBeenSent = true),
        )) {
            events.clear()
            val deletion = aDeletion { AgentPlatformResult.Failure(lost) }

            deletion.start()
            advanceUntilIdle()

            assertThat(events).containsExactly("steps", "marked", "DELETE /me", "credentials asked", "session ended: ${AccountEnd.CredentialsGone}")
                .inOrder()
            assertThat(pending.held).containsExactly(A_USER_ID.value)
            assertThat(deletion.progress.value).isEqualTo(AccountDeletion.Progress.Running)
        }
    }

    @Test
    fun `a check that fails or is refused, without the SDK's word, is no proof, and the session stays`() = runTest {
        for (check in listOf<() -> AgentPlatformResult<SignInMethodsResponse>>(
            { AgentPlatformResult.Failure(AgentPlatformError.Http(503)) },
            { AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false)) },
            { throw IllegalStateException("the check broke") },
            // An expired access token whose refresh couldn't run (Synapse down): the platform's 401 comes back as it is
            { AgentPlatformResult.Failure(AgentPlatformError.Http(401)) },
        )) {
            events.clear()
            credentials = check
            val deletion = aDeletion { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }

            deletion.start()
            advanceUntilIdle()

            assertThat(events).containsExactly("steps", "marked", "DELETE /me", "credentials asked", "steps undone", "mark cleared").inOrder()
            assertThat(deletion.progress.value).isEqualTo(AccountDeletion.Progress.Failed(DeletionFailure.Refused))
        }
    }

    @Test
    fun `one request per start, however many taps, and a retry after a failure is a new start`() = runTest {
        val answer = CompletableDeferred<AgentPlatformResult<DeleteMeResponse>>()
        var requests = 0
        val deletion = aDeletion {
            requests++
            answer.await()
        }

        assertThat(deletion.start()).isTrue()
        assertThat(deletion.start()).isFalse()
        runCurrent()
        assertThat(deletion.start()).isFalse()
        answer.complete(AgentPlatformResult.Failure(AgentPlatformError.Http(503)))
        advanceUntilIdle()
        assertThat(requests).isEqualTo(1)
        assertThat(deletion.progress.value).isEqualTo(AccountDeletion.Progress.Failed(DeletionFailure.Refused))

        // The person closes the failure, then deletes again
        deletion.dismissFailure()
        assertThat(deletion.progress.value).isEqualTo(AccountDeletion.Progress.Idle)
        assertThat(deletion.start()).isTrue()
        advanceUntilIdle()
        assertThat(requests).isEqualTo(2)
    }

    private fun success(): AgentPlatformResult<DeleteMeResponse> = AgentPlatformResult.Success(mockk(relaxed = true))

    private fun alive(): AgentPlatformResult<SignInMethodsResponse> =
        AgentPlatformResult.Success(SignInMethodsResponse(apple = false, appleAvailable = false, phrase = true))

    private fun TestScope.aDeletion(deleteMe: suspend () -> AgentPlatformResult<DeleteMeResponse>) = AccountDeletion(
        client = FakeAgentPlatformClient(
            me = object : MeApi by FakeMeApi() {
                override suspend fun deleteMe(): AgentPlatformResult<DeleteMeResponse> {
                    events += "DELETE /me"
                    return deleteMe()
                }

                override suspend fun getSignInMethods(): AgentPlatformResult<SignInMethodsResponse> {
                    events += "credentials asked"
                    return credentials()
                }
            },
        ),
        matrixClient = matrixClient,
        beforeSignOut = steps,
        pendingDeletions = pending,
        appCoroutineScope = this,
    )
}
