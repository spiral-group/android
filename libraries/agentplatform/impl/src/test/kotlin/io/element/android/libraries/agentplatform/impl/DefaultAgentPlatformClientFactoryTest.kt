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
import io.element.android.libraries.agentplatform.api.AgentPlatformTokenProvider
import io.element.android.libraries.agentplatform.api.isRateLimited
import io.element.android.libraries.agentplatform.api.isUnauthorized
import io.element.android.libraries.agentplatform.api.model.AiConsentRequest
import io.element.android.libraries.agentplatform.api.model.AiConsentResponse
import io.element.android.libraries.agentplatform.api.model.CreateFeedPostContent
import io.element.android.libraries.agentplatform.api.model.CreateFeedPostRequest
import io.element.android.libraries.agentplatform.api.model.DecideRequest
import io.element.android.libraries.agentplatform.api.model.EditAgentRequest
import io.element.android.libraries.agentplatform.api.model.FeedActivitySeenRequest
import io.element.android.libraries.agentplatform.api.model.PurgeResponse
import io.element.android.libraries.agentplatform.api.model.WaitlistJoinRequest
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformTokenProvider
import io.element.android.libraries.androidutils.json.DefaultJsonProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.tracing.LogLevel
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.network.interceptors.DynamicHttpLoggingInterceptor
import io.element.android.libraries.network.interceptors.UserAgentInterceptor
import io.element.android.libraries.network.useragent.SimpleUserAgentProvider
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.logging.HttpLoggingInterceptor
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DefaultAgentPlatformClientFactoryTest {
    private val server = MockWebServer()
    private val logs = mutableListOf<String>()
    private var locale = Locale.forLanguageTag("uk-UA")

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `a request carries the token and the app's language`() = runBlocking {
        enqueueConsent()
        enqueueConsent()
        val client = createClient()
        client.me.getAiConsent()
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/api/v1/me/ai-consent")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer token")
        assertThat(request.getHeader("Accept-Language")).isEqualTo("uk-UA")
        locale = Locale.ENGLISH
        client.me.getAiConsent()
        assertThat(server.takeRequest().getHeader("Accept-Language")).isEqualTo("en")
    }

    @Test
    fun `without a session the request goes out without a token`() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setResponseCode(401)) }
        val result = createClient(FakeAgentPlatformTokenProvider(token = null)).me.getAiConsent()
        assertThat(result.errorOrNull()!!.isUnauthorized).isTrue()
        repeat(2) { assertThat(server.takeRequest().getHeader("Authorization")).isNull() }
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun `an operation that takes no token is sent none`() = runBlocking {
        server.enqueue(json("""{"status":"ok"}""", 202))
        val result = createClient().waitlist.joinWaitlist(WaitlistJoinRequest(email = "a@b.c", lang = "en"))
        assertThat((result as AgentPlatformResult.Success).status).isEqualTo(202)
        assertThat(server.takeRequest().getHeader("Authorization")).isNull()
    }

    @Test
    fun `a 401 is answered once more with a refreshed token, body and all`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        enqueueConsent()
        val tokens = FakeAgentPlatformTokenProvider(refreshResult = { "newer" })
        val result = createClient(tokens).me.putAiConsent(AiConsentRequest(granted = true))
        assertThat(result.getOrNull()).isEqualTo(AiConsentResponse(currentVersion = "1", granted = true))
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertThat(first.getHeader("Authorization")).isEqualTo("Bearer token")
        assertThat(second.getHeader("Authorization")).isEqualTo("Bearer newer")
        assertThat(second.getHeader("Accept-Language")).isEqualTo("uk-UA")
        assertThat(first.body.readUtf8()).isEqualTo("""{"granted":true}""")
        assertThat(second.body.readUtf8()).isEqualTo("""{"granted":true}""")
        assertThat(tokens.rejectedTokens).isEqualTo(listOf("token"))
    }

    @Test
    fun `a post refused with a 401 is sent again with the same key and language`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(json(FEED_POST, 201))
        val request = CreateFeedPostRequest(CreateFeedPostContent(kind = "text", text = "Hello", mediaIds = emptyList()), idempotencyKey = "k1")
        val result = createClient(FakeAgentPlatformTokenProvider(refreshResult = { "newer" })).feed.createPost(request)
        assertThat((result as AgentPlatformResult.Success).status).isEqualTo(201)
        val (first, second) = List(2) { server.takeRequest() }
        assertThat(second.getHeader("Authorization")).isEqualTo("Bearer newer")
        assertThat(second.body.readUtf8()).isEqualTo(first.body.readUtf8())
        assertThat(listOf(first, second).map { it.getHeader("Accept-Language") }).containsExactly("uk-UA", "uk-UA").inOrder()
    }

    @Test
    fun `the feed's reads that the server words carry the app's language`() = runBlocking {
        repeat(3) { server.enqueue(json("""{"items":[],"unread":0}""")) }
        val client = createClient()
        client.feed.getLatest()
        client.feed.listAuthorPosts("@ann:spiral.md")
        client.feed.getNotices()
        repeat(3) { assertThat(server.takeRequest().getHeader("Accept-Language")).isEqualTo("uk-UA") }
    }

    @Test
    fun `a 401 without a newer token is answered once more, and then stands`() = runBlocking {
        listOf(null, "token").forEach { refreshed ->
            repeat(2) { server.enqueue(MockResponse().setResponseCode(401)) }
            val before = server.requestCount
            val result = createClient(FakeAgentPlatformTokenProvider(refreshResult = { refreshed })).me.getAiConsent()
            assertThat(result.errorOrNull()!!.isUnauthorized).isTrue()
            assertThat(server.requestCount).isEqualTo(before + 2)
        }
    }

    // A16-5
    @Test
    fun `the deletion of the account goes again only with a refreshed token after a 401, and never a third time`() = runBlocking {
        // An expired token: refused before anything ran, refreshed, sent again
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(json("""{"status":"purged","counts":{}}"""))
        createClient(FakeAgentPlatformTokenProvider(refreshResult = { "newer" })).me.deleteMe()
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("Authorization")).isEqualTo("Bearer token")
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("Authorization")).isEqualTo("Bearer newer")

        // Refused again with the refreshed token: final, no wait and no third try (the third 401 is the next case's)
        repeat(3) { server.enqueue(MockResponse().setResponseCode(401)) }
        val before = server.requestCount
        val refused = createClient(FakeAgentPlatformTokenProvider(refreshResult = { "newer" })).me.deleteMe()
        assertThat(refused.errorOrNull()!!.isUnauthorized).isTrue()
        assertThat(server.requestCount).isEqualTo(before + 2)

        // No newer token: one request
        val beforeNone = server.requestCount
        createClient(FakeAgentPlatformTokenProvider(refreshResult = { null })).me.deleteMe()
        assertThat(server.requestCount).isEqualTo(beforeNone + 1)

        // Any other answer is final
        server.enqueue(MockResponse().setResponseCode(503))
        val beforeServerError = server.requestCount
        createClient(FakeAgentPlatformTokenProvider(refreshResult = { "newer" })).me.deleteMe()
        assertThat(server.requestCount).isEqualTo(beforeServerError + 1)
    }

    @Test
    fun `a deletion's 2xx with counters this build doesn't know, or without them, is a write that landed, not a failure to send`() = runBlocking {
        server.enqueue(json("""{"status":"purged","counts":{"agents":1,"something_new":3}}"""))
        server.enqueue(json("""{"status":"purged"}""", 200))
        val client = createClient()
        repeat(2) {
            val result = client.me.deleteMe()
            // AccountDeletion takes either as the server's confirmation (decision 96)
            assertThat(result is AgentPlatformResult.Success || result.errorOrNull() is AgentPlatformError.Decoding).isTrue()
        }
    }

    @Test
    fun `the second try waits 700 ms and takes the token of then`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        enqueueConsent()
        var token = "token"
        val tokens = FakeAgentPlatformTokenProvider(
            tokenResult = { token },
            refreshResult = {
                token = "landed"
                null
            },
        )
        val start = System.nanoTime()
        val client = createFactory().create(server.url("/"), tokens)
        assertThat(client.me.getAiConsent().getOrNull()).isNotNull()
        assertThat((System.nanoTime() - start) / 1_000_000).isAtLeast(700)
        server.takeRequest()
        assertThat(server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer landed")
    }

    @Test
    fun `an operation goes out four times at most`() = runBlocking {
        repeat(5) { server.enqueue(MockResponse().setResponseCode(401)) }
        val result = createClient(FakeAgentPlatformTokenProvider(refreshResult = { "newer" })).me.getAiConsent()
        assertThat(result.errorOrNull()!!.isUnauthorized).isTrue()
        assertThat(server.requestCount).isEqualTo(4)
    }

    @Test
    fun `a token that cannot be read is a failure, not a crash, and nothing is sent`() = runBlocking {
        listOf(IllegalStateException("database"), CancellationException("signed out")).forEach { thrown ->
            val result = createClient(FakeAgentPlatformTokenProvider(tokenResult = { throw thrown })).me.getAiConsent()
            assertThat((result.errorOrNull() as AgentPlatformError.Network).mayHaveBeenSent).isFalse()
        }
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `a problem is decoded with its extension members and the wait`() = runBlocking {
        server.enqueue(
            problem(
                """{"type":"/errors/feed-rules-not-accepted","title":"Feed rules not accepted","status":409,"detail":"text","rules_version":"2026-10-27"}""",
                status = 409,
            ).setHeader("Retry-After", "12")
        )
        val error = createClient().feed.getLatest().errorOrNull() as AgentPlatformError.Http
        assertThat(error.status).isEqualTo(409)
        assertThat(error.problemType).isEqualTo(AgentPlatformProblemType.FeedRulesNotAccepted)
        assertThat(error.problem!!.rulesVersion).isEqualTo("2026-10-27")
        assertThat(error.retryAfter).isEqualTo(12.seconds)
        assertThat(error.message).isEqualTo("HTTP 409 /errors/feed-rules-not-accepted")
    }

    @Test
    fun `a problem type newer than the build, or a problem with a type alone, still says what it is`() = runBlocking {
        server.enqueue(problem("""{"type":"/errors/moon-phase","title":"t","status":422,"detail":"d","moon":{"phase":1}}""", status = 422))
        server.enqueue(problem("""{"type":"/errors/agent-paused"}""", status = 409))
        val client = createClient()
        assertThat((client.feed.getLatest().errorOrNull() as AgentPlatformError.Http).problemType)
            .isEqualTo(AgentPlatformProblemType.Unknown("/errors/moon-phase"))
        assertThat((client.feed.getLatest().errorOrNull() as AgentPlatformError.Http).problemType)
            .isEqualTo(AgentPlatformProblemType.AgentPaused)
    }

    @Test
    fun `an error that is not a problem keeps its status`() = runBlocking {
        val client = createClient()
        listOf(
            MockResponse().setResponseCode(502).setHeader("Content-Type", "text/html").setBody("<html>"),
            MockResponse().setResponseCode(502),
            problem("not JSON", status = 502),
            problem("""["list"]""", status = 502),
        ).forEach { response ->
            server.enqueue(response)
            val error = client.feed.getLatest().errorOrNull() as AgentPlatformError.Http
            assertThat(error.status).isEqualTo(502)
            assertThat(error.problem).isNull()
        }
    }

    @Test
    fun `a Retry-After that is not whole seconds is dropped`() = runBlocking {
        val client = createClient()
        listOf("Wed, 25 Nov 2026 12:00:00 GMT", "1.5", "-3", "").forEach { value ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", value))
            val error = client.feed.getLatest().errorOrNull() as AgentPlatformError.Http
            assertThat(error.isRateLimited).isTrue()
            assertThat(error.retryAfter).isNull()
        }
    }

    @Test
    fun `a success without a body`() = runBlocking {
        val client = createClient()
        server.enqueue(MockResponse().setResponseCode(204))
        assertThat(client.feed.putHide("post")).isEqualTo(AgentPlatformResult.Success(Unit, 204))
        // An operation that may answer a body or none.
        server.enqueue(MockResponse().setResponseCode(204))
        assertThat(client.voiceSessions.endOrPurge("session")).isEqualTo(AgentPlatformResult.Success(null, 204))
        server.enqueue(
            json("""{"audit_rows_purged":1,"budget_rows_purged":2,"session_id":"s","summary_purged":true,"transcripts_purged":3}""")
        )
        assertThat(client.voiceSessions.endOrPurge("session", purge = true).getOrNull()).isEqualTo(PurgeResponse(1, 2, "s", true, 3))
        // One that always answers a body.
        server.enqueue(MockResponse().setResponseCode(204))
        assertThat(client.me.getAiConsent().errorOrNull()).isInstanceOf(AgentPlatformError.Decoding::class.java)
    }

    @Test
    fun `a success this build cannot read is an error`() = runBlocking {
        val client = createClient()
        listOf("""{"granted":true}""", "not JSON", "", "null").forEach { body ->
            server.enqueue(json(body))
            assertThat(client.me.getAiConsent().errorOrNull()).isInstanceOf(AgentPlatformError.Decoding::class.java)
        }
    }

    @Test
    fun `no answer says whether the request may have been sent`() = runBlocking {
        // Twice: a read is sent again.
        repeat(2) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        server.enqueue(consent().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        val client = createClient()
        repeat(2) {
            assertThat((client.me.getAiConsent().errorOrNull() as AgentPlatformError.Network).mayHaveBeenSent).isTrue()
        }
        assertThat(server.requestCount).isEqualTo(3)
        val port = server.port
        server.shutdown()
        val error = createFactory().create("http://localhost:$port/".toHttpUrl(), FakeAgentPlatformTokenProvider()).me.getAiConsent().errorOrNull()
        assertThat((error as AgentPlatformError.Network).mayHaveBeenSent).isFalse()
    }

    @Test
    fun `a request refused with a 401 counts as not sent`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        val tokens = FakeAgentPlatformTokenProvider(refreshResult = { error("The refresh failed") })
        assertThat((createClient(tokens).me.getAiConsent().errorOrNull() as AgentPlatformError.Network).mayHaveBeenSent).isFalse()
    }

    @Test
    fun `a request that cannot be made is neither sent nor an answer that cannot be read`() = runBlocking {
        val error = createClient().approvals.fetchApproval("..").errorOrNull()
        assertThat(error).isInstanceOf(AgentPlatformError.InvalidRequest::class.java)
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `a read is sent again over a lost connection, a write never`() = runBlocking {
        val lost = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        val client = createClient()
        // Keeps a connection: OkHttp's own retry is for those.
        enqueueConsent()
        client.me.getAiConsent()
        server.enqueue(lost)
        enqueueConsent()
        assertThat(client.me.getAiConsent().getOrNull()).isNotNull()
        assertThat(server.requestCount).isEqualTo(3)

        listOf<suspend () -> AgentPlatformResult<*>>(
            { client.me.putAiConsent(AiConsentRequest(granted = true)) },
            { client.feed.putHide("id") },
            { client.agents.deleteAgent("id") },
            { client.agentSpaces.editAgent("id", EditAgentRequest()) },
            { client.approvals.decide("id", DecideRequest.Approve) },
        ).forEach { write ->
            enqueueConsent()
            assertThat(client.me.getAiConsent().getOrNull()).isNotNull()
            val before = server.requestCount
            server.enqueue(lost)
            assertThat((write().errorOrNull() as AgentPlatformError.Network).mayHaveBeenSent).isTrue()
            assertThat(server.requestCount).isEqualTo(before + 1)
        }
    }

    @Test
    fun `an export is asked for once`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        val error = createClient().me.exportMe().errorOrNull()
        assertThat((error as AgentPlatformError.Network).mayHaveBeenSent).isTrue()
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `a decision without an answer is given up on in time`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val error = createClient(oneShotTimeout = 1.seconds).approvals.decide("id", DecideRequest.Approve).errorOrNull()
        assertThat((error as AgentPlatformError.Network).mayHaveBeenSent).isTrue()
    }

    @Test
    fun `the time of a decision runs during a token refresh too`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        val tokens = FakeAgentPlatformTokenProvider(refreshResult = { awaitCancellation() })
        val error = withTimeout(10.seconds) {
            createClient(tokens, oneShotTimeout = 1.seconds).approvals.decide("id", DecideRequest.Approve).errorOrNull()
        }
        assertThat((error as AgentPlatformError.Network).mayHaveBeenSent).isFalse()
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `a refused decision is sent again with a refreshed token`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(409))
        val tokens = FakeAgentPlatformTokenProvider(refreshResult = { "newer" })
        val error = createClient(tokens).approvals.decide("id", DecideRequest.Edit("Hi")).errorOrNull()
        assertThat((error as AgentPlatformError.Http).status).isEqualTo(409)
        assertThat(server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer token")
        val second = server.takeRequest()
        assertThat(second.getHeader("Authorization")).isEqualTo("Bearer newer")
        assertThat(second.body.readUtf8()).isEqualTo("""{"action":"edit","new_body":"Hi"}""")
    }

    @Test
    fun `an answer that is not used gives its connection back`() = runBlocking {
        val long = MockResponse().setResponseCode(401).setBody("x".repeat(1_000_000))
        val base = OkHttpClient()
        // The refresh fails, and then the wait for the second try is cancelled.
        server.enqueue(long)
        createClient(FakeAgentPlatformTokenProvider(refreshResult = { error("The refresh failed") }), client = base).me.getAiConsent()
        server.enqueue(long)
        withTimeoutOrNull(1.seconds) {
            createFactory(base).create(server.url("/"), FakeAgentPlatformTokenProvider(), unauthorizedRetryDelay = 1.hours).me.getAiConsent()
        }
        withTimeout(10.seconds) {
            while (base.connectionPool.idleConnectionCount() != base.connectionPool.connectionCount()) delay(10.milliseconds)
        }
    }

    @Test
    fun `a redirect is not followed`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/elsewhere")))
        assertThat((createClient().me.getAiConsent().errorOrNull() as AgentPlatformError.Http).status).isEqualTo(302)
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `an error body is read up to 64 KB, and its loss leaves the status`() = runBlocking {
        val client = createClient()
        server.enqueue(problem("""{"type":"/errors/conflict","detail":"${"x".repeat(60_000)}"}""", status = 409))
        assertThat((client.feed.getLatest().errorOrNull() as AgentPlatformError.Http).problemType).isEqualTo(AgentPlatformProblemType.Conflict)
        server.enqueue(problem("""{"type":"/errors/conflict","detail":"${"x".repeat(70_000)}"}""", status = 409))
        assertThat((client.feed.getLatest().errorOrNull() as AgentPlatformError.Http).problem).isNull()
        server.enqueue(
            problem("""{"type":"/errors/conflict","detail":"text"}""", status = 409).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        )
        val error = client.feed.getLatest().errorOrNull() as AgentPlatformError.Http
        assertThat(error.status).isEqualTo(409)
        assertThat(error.problem).isNull()
    }

    @Test
    fun `an error quotes nothing of what could not be read`() = runBlocking {
        val client = createClient()
        server.enqueue(json("""{"granted":"secret-answer","current_version":{"a":1}}"""))
        val decoding = client.me.getAiConsent().errorOrNull()!!
        server.enqueue(problem("""{"type":"/errors/conflict","detail":"secret-detail"}""", status = 409))
        val http = client.me.getAiConsent().errorOrNull()!!
        val network = createClient(FakeAgentPlatformTokenProvider(tokenResult = { error("secret-token") })).me.getAiConsent().errorOrNull()!!
        val invalid = client.tools.deleteTool("secret-id", "..", "tool").errorOrNull()!!
        assertThat(listOf(decoding, http, network, invalid).map { it.javaClass }).containsExactly(
            AgentPlatformError.Decoding::class.java,
            AgentPlatformError.Http::class.java,
            AgentPlatformError.Network::class.java,
            AgentPlatformError.InvalidRequest::class.java,
        )
        listOf(decoding, http, network, invalid).forEach { error ->
            // As Timber writes it.
            assertThat(error.stackTraceToString()).doesNotContain("secret-")
        }
    }

    @Test
    fun `a document comes as the server wrote it`() = runBlocking {
        val document = """{ "b" : 1,  "a" : null }"""
        server.enqueue(json(document))
        val body = (createClient().me.exportMe() as AgentPlatformResult.Success).value
        assertThat(body.use { it.string() }).isEqualTo(document)
    }

    @Test
    fun `paths are encoded and what is not set stays out of the query and the body`() = runBlocking {
        val client = createClient()
        repeat(4) { server.enqueue(MockResponse().setResponseCode(500)) }
        client.feed.listAuthorPosts("@a/b?c:spiral.md", limit = 20)
        assertThat(server.takeRequest().requestUrl!!.toString())
            .isEqualTo(server.url("/").toString() + "api/v1/feed/authors/@a%2Fb%3Fc:spiral.md/posts?limit=20")
        client.agentSpaces.editAgent("id", EditAgentRequest(displayName = ""))
        assertThat(server.takeRequest().body.readUtf8()).isEqualTo("""{"display_name":""}""")
        client.approvals.decide("id", DecideRequest.Edit("Hi"))
        assertThat(server.takeRequest().body.readUtf8()).isEqualTo("""{"action":"edit","new_body":"Hi"}""")
        client.feed.postActivitySeen(FeedActivitySeenRequest(at = Instant.parse("2026-05-11T12:10:08.866997Z")))
        assertThat(server.takeRequest().body.readUtf8()).isEqualTo("""{"at":"2026-05-11T12:10:08.866997Z"}""")
    }

    @Test
    fun `an account whose server has no platform sends nothing`() = runBlocking {
        val tokens = FakeAgentPlatformTokenProvider(tokenResult = { error("Not to be read") })
        assertThat(createFactory().create(baseUrl = null, tokenProvider = tokens).me.getAiConsent().errorOrNull())
            .isInstanceOf(AgentPlatformError.NoPlatform::class.java)
        val client = createFactory().create(FakeMatrixClient(sessionId = SessionId("@alice:matrix.org")))
        assertThat(client.me.getAiConsent().errorOrNull()).isInstanceOf(AgentPlatformError.NoPlatform::class.java)
    }

    @Test
    fun `neither the token nor a body nor an id is written to the log, at any level`() = runBlocking {
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                logs += "$message ${t?.stackTraceToString().orEmpty()}"
            }
        }
        val elementLogging = DynamicHttpLoggingInterceptor(
            appPreferencesStore = InMemoryAppPreferencesStore(logLevel = LogLevel.TRACE),
            loggingInterceptor = HttpLoggingInterceptor { Timber.d(it) },
        )
        val anyLogging = HttpLoggingInterceptor { Timber.d(it) }.setLevel(HttpLoggingInterceptor.Level.BODY)
        val elementClient = OkHttpClient.Builder().addInterceptor(elementLogging).addNetworkInterceptor(anyLogging).build()
        Timber.plant(tree)
        try {
            val client = createClient(client = elementClient)
            server.enqueue(json("""{"kind":"private answer"}"""))
            client.approvals.decide("private-id", DecideRequest.Edit("private body"))
            server.enqueue(problem("""{"type":"/errors/conflict","detail":"private detail"}""", status = 409))
            client.feed.listAuthorPosts("@private:spiral.md", cursor = "private cursor")
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            client.approvals.decide("private-id", DecideRequest.Edit("private body"))
            assertThat(logs).hasSize(3)
            assertThat(logs[0]).startsWith("POST approvals.decide: HTTP 200, ")
            assertThat(logs[1]).startsWith("GET feed.listAuthorPosts: HTTP 409, ")
            assertThat(logs[2]).startsWith("POST approvals.decide: ")
            logs.forEach { line ->
                listOf("private", "Bearer", "token", "/api/").forEach { assertThat(line).doesNotContain(it) }
            }
            // Element's own client is untouched, and does log.
            enqueueConsent()
            elementClient.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
            assertThat(logs.size).isGreaterThan(3)
        } finally {
            Timber.uproot(tree)
        }
    }

    @Test
    fun `the app's user agent is kept`() = runBlocking {
        enqueueConsent()
        createClient(client = OkHttpClient.Builder().addInterceptor(UserAgentInterceptor(SimpleUserAgentProvider("Spiral/1"))).build()).me.getAiConsent()
        assertThat(server.takeRequest().getHeader("User-Agent")).isEqualTo("Spiral/1")
    }

    private fun createFactory(client: OkHttpClient = OkHttpClient()) = DefaultAgentPlatformClientFactory(
        okHttpClient = { client },
        jsonProvider = DefaultJsonProvider(),
        sessionStore = InMemorySessionStore(),
    )

    private fun createClient(
        tokenProvider: AgentPlatformTokenProvider = FakeAgentPlatformTokenProvider(),
        client: OkHttpClient = OkHttpClient(),
        oneShotTimeout: Duration = 40.seconds,
    ): AgentPlatformClient = createFactory(client).create(
        baseUrl = server.url("/"),
        tokenProvider = tokenProvider,
        locale = { locale },
        unauthorizedRetryDelay = 1.milliseconds,
        oneShotTimeout = oneShotTimeout,
    )

    private companion object {
        const val FEED_POST = """{"id":"p","author":{"mxid":"@a:s","official":false},"comments_enabled":true,""" +
            """"content":{"kind":"text","media":[],"sensitive":false,"text":"Hello"},"counts":{"comments":0,"likes":0,"shares":0},""" +
            """"created_at":"2026-11-25T10:00:00Z","state":"visible","viewer":{"hidden":false,"is_author":true,"liked":false}}"""
    }

    private fun consent() = json("""{"current_version":"1","granted":true}""")

    private fun enqueueConsent() = server.enqueue(consent())

    private fun json(body: String, status: Int = 200) = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun problem(body: String, status: Int) = json(body, status).setHeader("Content-Type", "application/problem+json")
}
