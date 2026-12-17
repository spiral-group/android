/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

import io.element.android.libraries.matrix.api.MatrixClient

/**
 * Makes the client of an account. Inside a session inject [AgentPlatformClient] itself;
 * this is for work outside one, such as a push.
 */
fun interface AgentPlatformClientFactory {
    fun create(matrixClient: MatrixClient): AgentPlatformClient
}
