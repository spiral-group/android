/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.model.ConfirmRequest
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.VerificationRepository
import io.element.android.libraries.agents.api.model.AgentVerification
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.impl.mapping.toAgentsResult
import io.element.android.libraries.agents.impl.mapping.toVerification
import io.element.android.libraries.di.SessionScope

@ContributesBinding(SessionScope::class)
class DefaultVerificationRepository(
    private val client: AgentPlatformClient,
) : VerificationRepository {
    override suspend fun fetch(id: VerificationId): AgentsResult<AgentVerification> =
        client.verifications.fetchDetail(id.value).toAgentsResult { it.toVerification() }

    override suspend fun confirm(id: VerificationId): AgentsResult<AgentVerification> =
        client.verifications.confirm(id.value, ConfirmRequest(comparisonAcknowledged = true)).toAgentsResult { it.toVerification() }

    override suspend fun reject(id: VerificationId): AgentsResult<AgentVerification> =
        client.verifications.reject(id.value).toAgentsResult { it.toVerification() }
}
