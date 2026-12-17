/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

internal class NoPlatformException : IOException("No platform for this account's server")

/** Refuses every request of an account whose server has no platform, before anything (its token above all) is sent. */
internal class NoPlatformInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response = throw NoPlatformException()
}
