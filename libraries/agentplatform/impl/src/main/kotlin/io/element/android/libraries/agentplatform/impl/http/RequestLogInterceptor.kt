/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import okhttp3.Interceptor
import okhttp3.Response
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The client's only log: method, operation, status and duration, or the kind of failure. Nothing a person wrote and no id:
 * no path, no query, no header, no body, no message of an exception.
 */
internal class RequestLogInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val start = System.nanoTime()
        fun log(outcome: String) {
            val duration = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            Timber.tag("AgentPlatform").d("%s %s: %s, %d ms", request.method, request.operationName, outcome, duration)
        }
        return try {
            chain.proceed(request).also { log("HTTP ${it.code}") }
        } catch (e: IOException) {
            log(e.javaClass.simpleName)
            throw e
        }
    }
}
