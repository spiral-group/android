/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import okhttp3.Interceptor
import okhttp3.Response
import retrofit2.http.Streaming
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Reads once more when the connection was lost before an answer, as a kept one is after a change of network.
 *
 * Reads only, and only here: OkHttp's own retry, which the client turns off, sends writes again as well. A timeout is not retried,
 * and neither is a read that streams: an export is recorded by the server each time it is asked for.
 */
internal class SafeRetryInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return try {
            chain.proceed(request)
        } catch (e: InterruptedIOException) {
            throw e
        } catch (e: IOException) {
            if (request.method != "GET" || request.isMarked<Streaming>() || chain.call().isCanceled()) throw e
            chain.proceed(request)
        }
    }
}
