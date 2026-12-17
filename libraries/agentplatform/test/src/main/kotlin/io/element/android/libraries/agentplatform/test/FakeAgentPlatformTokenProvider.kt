/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.test

import io.element.android.libraries.agentplatform.api.AgentPlatformTokenProvider

class FakeAgentPlatformTokenProvider(
    private val token: String? = "token",
    private val tokenResult: () -> String? = { token },
    private val refreshResult: suspend () -> String? = { null },
) : AgentPlatformTokenProvider {
    private val rejected = mutableListOf<String>()
    val rejectedTokens: List<String> get() = rejected

    override suspend fun currentAccessToken(): String? = tokenResult()

    override suspend fun refreshedAccessToken(rejected: String): String? {
        this.rejected += rejected
        return refreshResult()
    }
}
