/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.features.links.api.InviteLookupService
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.network.interceptors.UserAgentInterceptor
import io.element.android.libraries.spirallinks.InviteLookup
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * `GET <server>/join/{token}`, the page behind the link, asked for its JSON (W2, § 4.2). No session and no token of the person go with it.
 *
 * Of the app's interceptors only the user agent's is kept: Element's logging one writes whole URLs at the debug level, and this URL holds
 * the invitation (W2, § 1.6). The status code says nothing, only the body does.
 */
@ContributesBinding(AppScope::class)
class DefaultInviteLookupService internal constructor(
    okHttpClient: () -> OkHttpClient,
    private val dispatchers: CoroutineDispatchers,
    private val baseUrl: HttpUrl,
) : InviteLookupService {
    @Inject
    constructor(
        okHttpClient: () -> OkHttpClient,
        dispatchers: CoroutineDispatchers,
    ) : this(okHttpClient, dispatchers, SpiralEnvironment.PLATFORM_URL.toHttpUrl())

    private val client by lazy {
        okHttpClient().newBuilder().apply {
            interceptors().retainAll { it is UserAgentInterceptor }
            networkInterceptors().clear()
            callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            cache(null)
            followRedirects(false)
        }.build()
    }

    override suspend fun lookup(token: String): InviteLookup = withContext(dispatchers.io) {
        val url = baseUrl.newBuilder().addPathSegment("join").addPathSegment(token).build()
        val request = Request.Builder().url(url).header("Accept", "application/json").get().build()
        try {
            client.newCall(request).execute().use { response ->
                // The answer is a few hundred bytes: anything much longer isn't one
                val body = response.body.source()
                if (body.request(MAX_BODY_BYTES + 1)) InviteLookup.Failed else InviteLookup.read(body.buffer.readUtf8())
            }
        } catch (e: IOException) {
            // The exception's message may hold the URL
            Timber.w("The invitation could not be checked: ${e.javaClass.simpleName}")
            InviteLookup.Failed
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 15L
        const val MAX_BODY_BYTES = 16 * 1024L
    }
}
