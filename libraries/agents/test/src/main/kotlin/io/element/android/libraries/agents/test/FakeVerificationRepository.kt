/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.VerificationRepository
import io.element.android.libraries.agents.api.model.AgentVerification
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask

class FakeVerificationRepository(
    private val fetchResult: (VerificationId) -> AgentsResult<AgentVerification> = { lambdaError() },
    private val confirmResult: (VerificationId) -> AgentsResult<AgentVerification> = { lambdaError() },
    private val rejectResult: (VerificationId) -> AgentsResult<AgentVerification> = { lambdaError() },
) : VerificationRepository {
    override suspend fun fetch(id: VerificationId): AgentsResult<AgentVerification> = simulateLongTask { fetchResult(id) }

    override suspend fun confirm(id: VerificationId): AgentsResult<AgentVerification> = simulateLongTask { confirmResult(id) }

    override suspend fun reject(id: VerificationId): AgentsResult<AgentVerification> = simulateLongTask { rejectResult(id) }
}
