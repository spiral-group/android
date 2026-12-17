/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException

private const val MAX_ERROR_BODY_BYTES = 64L * 1024

/**
 * Keeps at most 64 KB of an error's body: Retrofit reads all of it into memory, whatever sent it.
 * A connection lost meanwhile leaves an empty body: the status is an answer.
 */
internal class ErrorBodyInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (response.isSuccessful) return response
        val body = try {
            response.peekBody(MAX_ERROR_BODY_BYTES)
        } catch (_: IOException) {
            "".toResponseBody(response.body.contentType())
        }
        response.close()
        return response.newBuilder().body(body).build()
    }
}
