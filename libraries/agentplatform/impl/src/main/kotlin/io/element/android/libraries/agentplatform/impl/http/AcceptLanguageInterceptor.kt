/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import okhttp3.Interceptor
import okhttp3.Response
import java.util.Locale

/**
 * Sends the language the app shows, so that an official post comes in it. Read per request: the language can change while the app runs.
 *
 * The default [Locale] is that language: with a per-app language Android sets it to the app's, not the phone's.
 */
internal class AcceptLanguageInterceptor(
    private val locale: () -> Locale,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder()
            .header("Accept-Language", locale().toLanguageTag())
            .build()
        return chain.proceed(request)
    }
}
