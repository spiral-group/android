/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.RegisterPushDeviceRequest
import io.element.android.libraries.agentplatform.api.model.RemovePushDeviceRequest
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformTokenProvider
import io.element.android.libraries.androidutils.json.DefaultJsonProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The two requests of the push registry, as the platform reads them (`src/api/routes/notifications.rs`, `RegisterPushDeviceRequest`). */
class PushDevicesWireTest {
    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `a registration posts exactly pushkey, app_id and client_secret`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(204))
        val result = client().notifications.registerPushDevice(
            RegisterPushDeviceRequest(appId = "md.spiral.messenger.android", pushkey = "cIi1m9n-T_6eV0xB5qWz3k", clientSecret = "a-secret"),
        )
        assertThat(result).isEqualTo(AgentPlatformResult.Success(Unit, 204))
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/api/v1/me/push-devices")
        assertThat(Json.parseToJsonElement(request.body.readUtf8()).jsonObject.mapValues { it.value.toString() }).containsExactly(
            "pushkey",
            "\"cIi1m9n-T_6eV0xB5qWz3k\"",
            "app_id",
            "\"md.spiral.messenger.android\"",
            "client_secret",
            "\"a-secret\"",
        )
    }

    @Test
    fun `a removal posts the key in the body only`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(204))
        val result = client().notifications.removePushDevice(RemovePushDeviceRequest(pushkey = "cIi1m9n-T_6eV0xB5qWz3k"))
        assertThat(result).isEqualTo(AgentPlatformResult.Success(Unit, 204))
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/api/v1/me/push-devices/remove")
        assertThat(Json.parseToJsonElement(request.body.readUtf8()).jsonObject.mapValues { it.value.toString() })
            .containsExactly("pushkey", "\"cIi1m9n-T_6eV0xB5qWz3k\"")
    }

    private fun client() = DefaultAgentPlatformClientFactory(
        okHttpClient = { OkHttpClient() },
        jsonProvider = DefaultJsonProvider(),
        sessionStore = InMemorySessionStore(),
    ).create(baseUrl = server.url("/"), tokenProvider = FakeAgentPlatformTokenProvider())
}
