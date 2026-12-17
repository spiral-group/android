/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.service

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.test.FeedVectors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class FeedErrorMappingTest {
    /** As the app's own `DefaultJsonProvider` reads a body. */
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `the errors of W12 § 13`() {
        val cases = FeedVectors.block("errors") as JsonArray
        assertThat(cases).hasSize(19)
        val wrong = cases.map { it as JsonArray }.mapNotNull { case ->
            val status = (case[0] as JsonPrimitive).int
            val type = (case[1] as? JsonPrimitive)?.takeUnless { case[1] is JsonNull }?.content
            val expected = (case[2] as JsonPrimitive).content
            val got = http(status, type).toFeedError().name
            "$status $type: got $got, expected $expected".takeIf { got != expected }
        }
        assertThat(wrong).isEmpty()
    }

    @Test
    fun `every problem type of the feed, as the wire sends it`() {
        val types = mapOf(
            "/errors/feed-not-found" to (404 to FeedError.NotFound),
            "/errors/feed-unavailable" to (503 to FeedError.Unavailable),
            "/errors/not-found" to (404 to FeedError.Unavailable),
            "/errors/feed-read-only" to (503 to FeedError.ReadOnly),
            "/errors/feed-temporarily-unavailable" to (503 to FeedError.TemporarilyUnavailable(4.seconds)),
            "/errors/feed-rules-not-accepted" to (409 to FeedError.RulesNotAccepted("2026-10-28")),
            "/errors/feed-duplicate" to (409 to FeedError.Duplicate),
            "/errors/feed-link-refused" to (422 to FeedError.LinkRefused),
            "/errors/feed-media-refused" to (422 to FeedError.MediaRefused),
            "/errors/idempotency-key-reused" to (422 to FeedError.IdempotencyKeyReused),
            "/errors/feed-suspended" to (403 to FeedError.Suspended),
            "/errors/too-many-requests" to (429 to FeedError.RateLimited(4.seconds)),
            "/errors/feed-media-check-unavailable" to (503 to FeedError.MediaCheckUnavailable),
            "/errors/feed-share-bridged-room" to (422 to FeedError.ShareBridgedRoom),
            "/errors/unprocessable-entity" to (422 to FeedError.Unprocessable),
            // Newer than the build: by its status.
            "/errors/moon-phase" to (418 to FeedError.Server(418)),
        )
        types.forEach { (type, expected) ->
            val (status, error) = expected
            val body = """{"type":"$type","title":"t","status":$status,"detail":"what someone wrote","rules_version":"2026-10-28","x":{"y":1}}"""
            val problem = json.decodeFromString<ProblemDetails>(body)
            assertThat(AgentPlatformError.Http(status, problem, retryAfter = 4.seconds).toFeedError()).isEqualTo(error)
        }
    }

    @Test
    fun `a 429 with no problem body keeps its wait`() {
        assertThat(AgentPlatformError.Http(429, problem = null, retryAfter = 7.seconds).toFeedError(FeedRoute.Page))
            .isEqualTo(FeedError.RateLimited(7.seconds))
        assertThat(AgentPlatformError.Http(429, problem = null, retryAfter = null).toFeedError(FeedRoute.Page))
            .isEqualTo(FeedError.RateLimited(null))
    }

    @Test
    fun `a 404 is final only with the feed's own type`() {
        assertThat(http(404, null).toFeedError(FeedRoute.Post)).isEqualTo(FeedError.Server(404))
        assertThat(http(404, "/errors/internal").toFeedError(FeedRoute.Lookup)).isEqualTo(FeedError.Server(404))
        assertThat(http(404, "/errors/feed-not-found").toFeedError(FeedRoute.Post)).isEqualTo(FeedError.NotFound)
    }

    @Test
    fun `a 400 by its route and its cursor`() {
        val validation = "/errors/validation-failed"
        // With a cursor: start from the first page, unless the problem says otherwise.
        listOf(FeedRoute.Page, FeedRoute.Lookup).forEach { route ->
            assertThat(http(400, null).toFeedError(route, cursor = "c")).isEqualTo(FeedError.InvalidCursor)
            assertThat(http(400, validation).toFeedError(route, cursor = "c")).isEqualTo(FeedError.InvalidCursor)
            assertThat(http(400, "/errors/feed-unavailable").toFeedError(route, cursor = "c")).isEqualTo(FeedError.Unavailable)
        }
        // Without one.
        assertThat(http(400, validation).toFeedError(FeedRoute.Page)).isEqualTo(FeedError.Server(400))
        assertThat(http(400, validation).toFeedError(FeedRoute.Lookup)).isEqualTo(FeedError.NotFound)
        assertThat(http(400, null).toFeedError(FeedRoute.Post)).isEqualTo(FeedError.NotFound)
        assertThat(http(400, "/errors/feed-link-refused").toFeedError(FeedRoute.Body)).isEqualTo(FeedError.LinkRefused)
        assertThat(http(400, null).toFeedError(FeedRoute.Body)).isEqualTo(FeedError.Server(400))
        assertThat(http(400, "/errors/feed-link-refused").toFeedError(FeedRoute.Other)).isEqualTo(FeedError.Server(400))
        // A route without cursors doesn't take one as a cursor's.
        assertThat(http(400, null).toFeedError(FeedRoute.Other, cursor = "c")).isEqualTo(FeedError.Server(400))
    }

    @Test
    fun `only no answer blames the connection`() {
        listOf(
            AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false),
            AgentPlatformError.Network("SocketTimeoutException", mayHaveBeenSent = true),
            AgentPlatformError.Decoding("SerializationException"),
            AgentPlatformError.InvalidRequest("IllegalArgumentException"),
            AgentPlatformError.NoPlatform(),
        ).forEach { assertThat(it.toFeedError(FeedRoute.Page)).isEqualTo(FeedError.Transport) }
        assertThat(http(500, "/errors/internal").toFeedError(FeedRoute.Page)).isEqualTo(FeedError.Server(500))
    }

    private fun http(status: Int, type: String?) = AgentPlatformError.Http(status, type?.let { ProblemDetails(type = it, status = status) })

    private val FeedError.name: String
        get() = when (this) {
            is FeedError.Server -> "Server($status)"
            is FeedError.TemporarilyUnavailable -> "TemporarilyUnavailable"
            is FeedError.RateLimited -> "RateLimited"
            is FeedError.RulesNotAccepted -> "RulesNotAccepted"
            else -> toString()
        }
}
