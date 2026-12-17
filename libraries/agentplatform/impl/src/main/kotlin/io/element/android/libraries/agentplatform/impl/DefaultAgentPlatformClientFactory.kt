/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agentplatform.api.AgentPlatformTokenProvider
import io.element.android.libraries.agentplatform.api.OneShot
import io.element.android.libraries.agentplatform.impl.http.AcceptLanguageInterceptor
import io.element.android.libraries.agentplatform.impl.http.AgentPlatformResultCallAdapterFactory
import io.element.android.libraries.agentplatform.impl.http.AuthInterceptor
import io.element.android.libraries.agentplatform.impl.http.ErrorBodyInterceptor
import io.element.android.libraries.agentplatform.impl.http.NoPlatformInterceptor
import io.element.android.libraries.agentplatform.impl.http.RequestLogInterceptor
import io.element.android.libraries.agentplatform.impl.http.SafeRetryInterceptor
import io.element.android.libraries.agentplatform.impl.http.SendTracker
import io.element.android.libraries.agentplatform.impl.http.isMarked
import io.element.android.libraries.androidutils.json.JsonProvider
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.network.interceptors.UserAgentInterceptor
import io.element.android.libraries.sessionstorage.api.SessionStore
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

@ContributesBinding(AppScope::class)
class DefaultAgentPlatformClientFactory(
    private val okHttpClient: () -> OkHttpClient,
    private val jsonProvider: JsonProvider,
    private val sessionStore: SessionStore,
) : AgentPlatformClientFactory {
    override fun create(matrixClient: MatrixClient): AgentPlatformClient {
        val environment = AgentPlatformEnvironment.of(serverName = matrixClient.sessionId.domainName)
        return create(
            baseUrl = environment?.platformUrl?.toHttpUrl(),
            tokenProvider = MatrixTokenProvider(matrixClient, sessionStore),
        )
    }

    /** Without a [baseUrl] (the account's server has no platform) every call fails without being sent. */
    internal fun create(
        baseUrl: HttpUrl?,
        tokenProvider: AgentPlatformTokenProvider,
        locale: () -> Locale = Locale::getDefault,
        unauthorizedRetryDelay: Duration = AuthInterceptor.defaultRetryDelay,
        oneShotTimeout: Duration = defaultOneShotTimeout,
    ): AgentPlatformClient {
        val json = jsonProvider()
        // The HTTP clients are made on the first call, as in RetrofitFactory.
        val httpClient by lazy { httpClient(hasPlatform = baseUrl != null, tokenProvider, locale, unauthorizedRetryDelay) }
        val oneShotHttpClient by lazy { httpClient.newBuilder().callTimeout(oneShotTimeout.toJavaDuration()).build() }
        val retrofit = Retrofit.Builder()
            .baseUrl(baseUrl ?: noPlatformUrl)
            .addCallAdapterFactory(AgentPlatformResultCallAdapterFactory(json))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .callFactory { request ->
                val client = if (request.isMarked<OneShot>()) oneShotHttpClient else httpClient
                client.newCall(request.newBuilder().tag(SendTracker::class.java, SendTracker()).build())
            }
            .build()
        return RetrofitAgentPlatformClient(retrofit)
    }

    /**
     * A client of the platform's own, with the app's timeouts, connection pool and user agent.
     *
     * Of the app's interceptors only the user agent's is kept: Element's logging one writes whole headers and bodies to the log at the
     * debug level, and here those are the person's token and what was written to them. [RequestLogInterceptor] is the only log.
     * There is no cache, in memory or on disk, and no redirect is followed: the API sends none, and a token must not go along with one.
     *
     * OkHttp sends a request again by itself when a connection it reuses turns out to be dead, a write included. That is off;
     * [SafeRetryInterceptor] does it for reads.
     */
    private fun httpClient(
        hasPlatform: Boolean,
        tokenProvider: AgentPlatformTokenProvider,
        locale: () -> Locale,
        unauthorizedRetryDelay: Duration,
    ): OkHttpClient = okHttpClient().newBuilder().apply {
        interceptors().retainAll { it is UserAgentInterceptor }
        networkInterceptors().clear()
        if (!hasPlatform) {
            interceptors().add(0, NoPlatformInterceptor())
        }
        addInterceptor(ErrorBodyInterceptor())
        addInterceptor(AcceptLanguageInterceptor(locale))
        addInterceptor(RequestLogInterceptor())
        addInterceptor(AuthInterceptor(tokenProvider, unauthorizedRetryDelay))
        addInterceptor(SafeRetryInterceptor())
        retryOnConnectionFailure(false)
        eventListener(SendTracker.Listener)
        cache(null)
        followRedirects(false)
    }.build()

    private companion object {
        val defaultOneShotTimeout = 40.seconds
        val noPlatformUrl = "https://no-platform.invalid/".toHttpUrl()
    }
}
