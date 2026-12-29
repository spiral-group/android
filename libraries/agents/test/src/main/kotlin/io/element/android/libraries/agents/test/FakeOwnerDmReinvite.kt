/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.MessageDeadline
import io.element.android.libraries.agents.api.OwnerDmReinvite
import io.element.android.libraries.agents.api.OwnerDmReinviteResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.tests.testutils.lambda.lambdaError
import kotlin.time.Duration

/** Answers what [result] says, by default a failure of the test; records whom it was asked about. */
class FakeOwnerDmReinvite(
    var result: suspend (AgentId) -> OwnerDmReinviteResult = { lambdaError() },
) : OwnerDmReinvite {
    val asked = mutableListOf<AgentId>()

    /** The share of Message's deadline each call had for its room when it was asked. */
    val roomWaits = mutableListOf<Duration>()

    /** Whether each call waited for an invite to reach the device. */
    val waitsForAnInvite = mutableListOf<Boolean>()

    override suspend fun reinvite(agentId: AgentId, deadline: MessageDeadline, waitsForAnInvite: Boolean): OwnerDmReinviteResult {
        asked += agentId
        roomWaits += deadline.stageWait
        this.waitsForAnInvite += waitsForAnInvite
        return result(agentId)
    }
}
