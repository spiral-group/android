/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.model.ConfirmRequest
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeVerificationsApi
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentVerificationState
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultVerificationRepositoryTest {
    private val id = VerificationId.of("V1")

    @Test
    fun `confirming says the emojis were compared, and only that`() = runTest {
        val confirm = lambdaRecorder { _: String, _: ConfirmRequest -> aVerificationResponse(state = "awaiting_remote_done").asSuccess() }
        val result = createRepository(FakeVerificationsApi(confirmResult = confirm)).confirm(id)
        assertThat((result as AgentsResult.Success).value.state).isEqualTo(AgentVerificationState.AwaitingRemoteDone)
        confirm.assertions().isCalledOnce().with(value("v1"), value(ConfirmRequest(comparisonAcknowledged = true)))
    }

    @Test
    fun `reading and rejecting confirm nothing`() = runTest {
        val repository = createRepository(
            FakeVerificationsApi(
                fetchDetailResult = { aVerificationResponse().asSuccess() },
                rejectResult = { aVerificationResponse(state = "cancelled", cancelCode = "m.user").asSuccess() },
            )
        )
        assertThat((repository.fetch(id) as AgentsResult.Success).value.state).isInstanceOf(AgentVerificationState.Review::class.java)
        assertThat((repository.reject(id) as AgentsResult.Success).value.state).isEqualTo(AgentVerificationState.Cancelled("m.user"))
    }

    @Test
    fun `a conflict is told from another failure`() = runTest {
        val conflict = createRepository(FakeVerificationsApi(confirmResult = { _, _ -> httpFailure(409, "/errors/conflict") }))
        assertThat(conflict.confirm(id)).isEqualTo(AgentsResult.Failure(AgentsError.Conflict))
        val gone = createRepository(FakeVerificationsApi(fetchDetailResult = { httpFailure(404) }))
        assertThat(gone.fetch(id)).isEqualTo(AgentsResult.Failure(AgentsError.NotFound))
    }

    private fun createRepository(api: FakeVerificationsApi) = DefaultVerificationRepository(FakeAgentPlatformClient(verifications = api))
}
