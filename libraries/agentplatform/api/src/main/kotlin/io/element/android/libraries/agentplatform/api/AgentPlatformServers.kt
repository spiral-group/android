/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

import io.element.android.libraries.matrix.api.core.SessionId

/** [AgentPlatformAvailability] for work outside a session graph, such as a call. */
fun interface AgentPlatformServers {
    fun hasPlatform(sessionId: SessionId): Boolean
}
