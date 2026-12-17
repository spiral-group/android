/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agentplatform.api.AgentPlatformAvailability
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient

/** The same rule as the client's address: the account's server name ([AgentPlatformEnvironment]). */
@ContributesBinding(SessionScope::class)
class DefaultAgentPlatformAvailability(
    private val matrixClient: MatrixClient,
) : AgentPlatformAvailability {
    override fun isAvailable(): Boolean = AgentPlatformEnvironment.of(serverName = matrixClient.sessionId.domainName) != null
}
