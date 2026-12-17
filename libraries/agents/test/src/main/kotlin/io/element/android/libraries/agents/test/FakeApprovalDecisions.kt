/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.SettledOutcome
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask

class FakeApprovalDecisions(
    private val fetchResult: (ApprovalId) -> AgentsResult<Approval> = { lambdaError() },
    private val decideResult: (ApprovalId, ApprovalDecision) -> DecideOutcome = { _, _ -> lambdaError() },
    private val settleResult: (ApprovalId, ApprovalDecision, UserId) -> SettledOutcome = { _, _, _ -> lambdaError() },
) : ApprovalDecisions {
    override suspend fun fetch(id: ApprovalId): AgentsResult<Approval> = simulateLongTask { fetchResult(id) }

    override suspend fun decide(id: ApprovalId, decision: ApprovalDecision): DecideOutcome = simulateLongTask { decideResult(id, decision) }

    override suspend fun settle(id: ApprovalId, decision: ApprovalDecision, me: UserId): SettledOutcome =
        simulateLongTask { settleResult(id, decision, me) }
}
