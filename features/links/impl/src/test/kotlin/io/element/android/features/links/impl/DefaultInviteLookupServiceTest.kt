/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.spirallinks.InviteLookup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test

/** W2 § 4.2: the request and how its answer is read. */
class DefaultInviteLookupServiceTest {
    private val server = MockWebServer()
    private val loggedUrls = mutableListOf<String>()

    // Stands for Element's logging interceptor, which writes whole URLs
    private val appClient = OkHttpClient.Builder()
        .addInterceptor(
            Interceptor { chain ->
                loggedUrls += chain.request().url.toString()
                chain.proceed(chain.request())
            }
        )
        .build()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    private fun service() = DefaultInviteLookupService(
        okHttpClient = { appClient },
        dispatchers = CoroutineDispatchers(io = Dispatchers.IO, computation = Dispatchers.IO, main = Dispatchers.IO),
        baseUrl = server.url("/"),
    )

    @Test
    fun `asks the invitation's page for its JSON, without a session`() = runTest {
        server.enqueue(MockResponse().setBody("""{"state":"valid","inviter":{"display_name":"Ann","avatar_url":null,"mxid":"@ann:spiral.md"}}"""))
        val result = service().lookup("T1234")
        assertThat(result).isEqualTo(InviteLookup.Valid(InviteLookup.Inviter("Ann", "@ann:spiral.md")))
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("GET")
        assertThat(request.path).isEqualTo("/join/T1234")
        assertThat(request.getHeader("Accept")).isEqualTo("application/json")
        assertThat(request.getHeader("Authorization")).isNull()
    }

    @Test
    fun `the app's other interceptors don't see the URL`() = runTest {
        server.enqueue(MockResponse().setBody("""{"state":"invalid","inviter":null}"""))
        service().lookup("T1234")
        assertThat(loggedUrls).isEmpty()
    }

    @Test
    fun `the status code says nothing, the body does`() = runTest {
        server.enqueue(MockResponse().setResponseCode(410).setBody("""{"state":"expired","inviter":null}"""))
        assertThat(service().lookup("T1234")).isEqualTo(InviteLookup.Dead.Expired)
        server.enqueue(MockResponse().setResponseCode(503))
        assertThat(service().lookup("T1234")).isEqualTo(InviteLookup.Failed)
    }

    @Test
    fun `no answer is a failed check`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertThat(service().lookup("T1234")).isEqualTo(InviteLookup.Failed)
    }

    @Test
    fun `a redirect is not followed`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/elsewhere")))
        assertThat(service().lookup("T1234")).isEqualTo(InviteLookup.Failed)
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `an answer far longer than one is a failed check`() = runTest {
        server.enqueue(MockResponse().setBody("""{"state":"valid","inviter":null,"pad":"${"x".repeat(20_000)}"}"""))
        assertThat(service().lookup("T1234")).isEqualTo(InviteLookup.Failed)
    }
}
