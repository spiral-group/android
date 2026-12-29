/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import io.element.android.libraries.agentplatform.api.AgentPlatformTokenProvider
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

private val refreshTimeout = 30.seconds

/**
 * The account's Matrix access token, as the session store has it: the Rust SDK writes a refreshed one there before it goes on.
 *
 * Reads the store on every request, so a token refreshed anywhere is used at once, and nothing is left after the sign-out. After a `401`
 * the SDK gives a newer one, one refresh at a time with the platform sync's stream (R1), so a burst of refused requests and the stream
 * cause one refresh.
 */
internal class MatrixTokenProvider(
    private val matrixClient: MatrixClient,
    private val sessionStore: SessionStore,
) : AgentPlatformTokenProvider {
    override suspend fun currentAccessToken(): String? = sessionStore.getSession(matrixClient.sessionId.value)?.accessToken

    override suspend fun refreshedAccessToken(rejected: String): String? {
        // In the session's scope, not the caller's: a screen closed meanwhile must not cancel a refresh that may rotate the refresh token.
        // A sign-out cancels it, and then there is no newer token.
        val refresh = matrixClient.sessionCoroutineScope.async {
            runCatchingExceptions { matrixClient.spiral.newerAccessToken(rejected) }.getOrNull()
        }
        // The wait has its own limit: the SDK's call may not notice that its time is up.
        val token = withTimeoutOrNull(refreshTimeout) {
            try {
                refresh.await()
            } catch (ignored: CancellationException) {
                // The refresh's own cancellation, by a sign-out; the caller's goes on.
                currentCoroutineContext().ensureActive()
                null
            }
        }
        if (token == null) {
            Timber.tag("AgentPlatform").i("No newer access token after a 401")
        }
        return token
    }
}
