/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agentplatform.api.AgentPlatformServers
import io.element.android.libraries.matrix.api.core.SessionId

@ContributesBinding(AppScope::class)
class DefaultAgentPlatformServers : AgentPlatformServers {
    override fun hasPlatform(sessionId: SessionId): Boolean = AgentPlatformEnvironment.of(serverName = sessionId.domainName) != null
}
