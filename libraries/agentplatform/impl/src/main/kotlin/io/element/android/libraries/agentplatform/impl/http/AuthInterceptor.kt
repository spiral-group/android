/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import io.element.android.libraries.agentplatform.api.AgentPlatformTokenProvider
import io.element.android.libraries.agentplatform.api.Unauthenticated
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.HttpURLConnection
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private val cancellationCheckInterval = 100.milliseconds

/**
 * Sends the account's token with every request, and answers a `401` as iOS does:
 *
 * 1. once more at once, with a newer token, when there is one;
 * 2. still `401`: the whole of it once more after [retryDelay], for a token that is just being refreshed elsewhere.
 *
 * So an operation is refused four times at most. Without a session it goes out without a token, and the server's `401` is the caller's cue.
 * A body that can be sent only once is not sent again. The deletion of the account (A16-5) is sent again only in step 1: the platform
 * refuses a token before any handler runs, so after a `401` nothing happened, and a refreshed token is a new chance; a refresh that
 * found nothing newer, or any other answer, is final.
 */
internal class AuthInterceptor(
    private val tokenProvider: AgentPlatformTokenProvider,
    private val retryDelay: Duration = defaultRetryDelay,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.isMarked<Unauthenticated>()) return chain.proceed(request)

        val first = attempt(chain, request)
        if (!first.isRefused || !request.mayBeResent || request.isAccountDeletion) return first
        first.closingOnFailure { blocking(chain) { delay(retryDelay) } }
        first.close()
        return attempt(chain, request)
    }

    private fun attempt(chain: Interceptor.Chain, request: Request): Response {
        val token = blocking(chain) { tokenProvider.currentAccessToken() } ?: return chain.proceed(request)
        val response = chain.proceed(request.withToken(token))
        if (!response.isRefused || !request.mayBeResent) return response

        val refreshed = response.closingOnFailure {
            blocking(chain) { tokenProvider.refreshedAccessToken(rejected = token) }
        }
        if (refreshed == null || refreshed == token) return response
        response.close()
        return chain.proceed(request.withToken(refreshed))
    }

    private val Response.isRefused get() = code == HttpURLConnection.HTTP_UNAUTHORIZED

    private val Request.mayBeResent get() = body?.isOneShot() != true

    private val Request.isAccountDeletion get() = operationName == DELETE_ACCOUNT

    /** An answer nobody will read holds its connection until it is closed. */
    private inline fun <T> Response.closingOnFailure(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        close()
        throw e
    }

    /**
     * An interceptor runs on OkHttp's own threads, so blocking one is fine. It stops when the call is cancelled or out of time, which
     * OkHttp does not tell a thread that waits. What it throws must be an [IOException]: OkHttp crashes the app on anything else,
     * a cancellation included.
     */
    private fun <T> blocking(chain: Interceptor.Chain, block: suspend () -> T): T = try {
        runBlocking {
            val work = async { block() }
            while (withTimeoutOrNull(cancellationCheckInterval) { work.join() } == null) {
                if (chain.call().isCanceled()) work.cancel()
            }
            work.await()
        }
    } catch (e: Exception) {
        throw IOException("No access token", e)
    }

    private fun Request.withToken(token: String) = newBuilder().header("Authorization", "Bearer $token").build()

    companion object {
        val defaultRetryDelay = 700.milliseconds

        /** Sent again only with a refreshed token after a `401` (A16-5). */
        private const val DELETE_ACCOUNT = "me.deleteMe"
    }
}
