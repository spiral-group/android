/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformProblemType
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformTokenProvider
import io.element.android.libraries.androidutils.json.DefaultJsonProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The Agent Center's requests on the wire (docs/API.md of the platform, voice sessions), and their answers handed over as they came. */
class RawAnswersWireTest {
    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `each operation's method, path and body`() = runBlocking<Unit> {
        val body = """{"state":"enabled","revision":4}"""
        val json = body.toByteArray().toRequestBody("application/json".toMediaType())
        val operations = listOf<Pair<String, suspend AgentPlatformClient.() -> AgentPlatformResult<ResponseBody?>>>(
            "GET /api/v1/voice-sessions?limit=50" to { voiceSessions.listForOwnerRaw(limit = 50) },
            "GET /api/v1/voice-sessions/s/controls" to { sessionControls.getSessionControlsRaw("s") },
            "PUT /api/v1/voice-sessions/s/controls/recording" to { sessionControls.putSessionControlRaw("s", "recording", json) },
            "GET /api/v1/voice-sessions/s" to { voiceSessions.fetchSessionRaw("s") },
            "GET /api/v1/agents/a/voice-sessions/join-check?room_id=%21r%3Aspiral.md" to { voiceSessions.joinCheckRaw("a", "!r:spiral.md") },
            "POST /api/v1/agents/a/voice-sessions" to { voiceSessions.attachRaw("a", json) },
            "DELETE /api/v1/voice-sessions/s" to { voiceSessions.endOrPurgeRaw("s") },
            "GET /api/v1/me/phone" to { me.getPhoneRaw() },
            "POST /api/v1/contacts/lookup" to { me.lookupContactsRaw(json) },
            "GET /api/v1/agents/a/usage" to { agentSpaces.fetchAgentUsageRaw("a") },
        )
        val client = client()
        operations.forEach { (line, operation) ->
            server.enqueue(MockResponse().setBody("{}"))
            assertThat((client.operation() as AgentPlatformResult.Success).value?.string()).isEqualTo("{}")
            val request = server.takeRequest()
            assertThat("${request.method} ${request.path}").isEqualTo(line)
            assertThat(request.getHeader("Authorization")).isEqualTo("Bearer token")
            val hasBody = request.method == "PUT" || request.method == "POST"
            assertThat(request.body.readUtf8()).isEqualTo(if (hasBody) body else "")
            if (hasBody) assertThat(request.getHeader("Content-Type")).isEqualTo("application/json")
        }
    }

    @Test
    fun `a success keeps its status and its body, or none`() = runBlocking<Unit> {
        val client = client()
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"session_id":"s","new":[1]}"""))
        val accepted = client.voiceSessions.endOrPurgeRaw("s") as AgentPlatformResult.Success
        assertThat(accepted.status to accepted.value?.string()).isEqualTo(202 to """{"session_id":"s","new":[1]}""")
        server.enqueue(MockResponse().setResponseCode(204))
        assertThat(client.voiceSessions.endOrPurgeRaw("s")).isEqualTo(AgentPlatformResult.Success(null, 204))
    }

    @Test
    fun `a failure keeps its body, a problem's and a proxy's page`() = runBlocking<Unit> {
        val client = client()
        val problem = """{"type":"/errors/translation-paused","reason":"moon_phase"}"""
        server.enqueue(MockResponse().setResponseCode(422).setHeader("Content-Type", "application/problem+json").setBody(problem))
        val refused = client.voiceSessions.fetchSessionRaw("s").errorOrNull() as AgentPlatformError.Http
        assertThat(refused.body).isEqualTo(problem)
        assertThat(refused.problemType).isEqualTo(AgentPlatformProblemType.TranslationPaused)
        // Nothing of it in what a log line would show
        assertThat(refused.message).doesNotContain("moon")

        server.enqueue(MockResponse().setResponseCode(502).setHeader("Content-Type", "text/html").setBody("<html>"))
        val proxy = client.voiceSessions.fetchSessionRaw("s").errorOrNull() as AgentPlatformError.Http
        assertThat(proxy.body to proxy.problem).isEqualTo("<html>" to null)
        server.enqueue(MockResponse().setResponseCode(500))
        assertThat((client.voiceSessions.fetchSessionRaw("s").errorOrNull() as AgentPlatformError.Http).body).isEmpty()
    }

    @Test
    fun `a read over a lost connection goes once more, a removal doesn't, and an answer cut short is none`() = runBlocking<Unit> {
        val client = client()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setBody("{}"))
        assertThat(client.sessionControls.getSessionControlsRaw("s").getOrNull()?.string()).isEqualTo("{}")
        assertThat(server.requestCount).isEqualTo(2)

        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertThat(client.voiceSessions.endOrPurgeRaw("s").errorOrNull()).isInstanceOf(AgentPlatformError.Network::class.java)
        assertThat(server.requestCount).isEqualTo(3)

        server.enqueue(MockResponse().setBody("x".repeat(10_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertThat(client.voiceSessions.endOrPurgeRaw("s").errorOrNull()).isInstanceOf(AgentPlatformError.Network::class.java)
    }

    private fun client() = DefaultAgentPlatformClientFactory(
        okHttpClient = { OkHttpClient() },
        jsonProvider = DefaultJsonProvider(),
        sessionStore = InMemorySessionStore(),
    ).create(baseUrl = server.url("/"), tokenProvider = FakeAgentPlatformTokenProvider())
}
