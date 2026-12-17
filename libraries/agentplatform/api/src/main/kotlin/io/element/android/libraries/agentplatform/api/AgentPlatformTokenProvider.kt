/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

/** The bearer token of the platform API: the account's Matrix access token. */
interface AgentPlatformTokenProvider {
    /** The token to send, or `null` when there is no session: the request then goes out without one. */
    suspend fun currentAccessToken(): String?

    /**
     * A token newer than [rejected], which the server has just answered `401` to, or `null` when there is none.
     * A token lives minutes, and the platform can refuse it before the Matrix SDK has had a reason to refresh it.
     */
    suspend fun refreshedAccessToken(rejected: String): String?
}
