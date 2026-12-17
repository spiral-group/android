/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.approval

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.api.ApprovalDecisionsFactory
import io.element.android.libraries.matrix.api.MatrixClient

@ContributesBinding(AppScope::class)
class DefaultApprovalDecisionsFactory(
    private val clientFactory: AgentPlatformClientFactory,
    private val inFlight: ApprovalsInFlight,
) : ApprovalDecisionsFactory {
    override fun create(matrixClient: MatrixClient): ApprovalDecisions = DefaultApprovalDecisions(
        client = clientFactory.create(matrixClient),
        inFlight = inFlight,
        sessionCoroutineScope = matrixClient.sessionCoroutineScope,
    )
}
