/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.service

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.CreateFeedPostRequest
import io.element.android.libraries.agentplatform.api.model.FeedReportReceipt
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeFeedApi
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.feed.api.model.FeedReportTarget
import io.element.android.libraries.feed.impl.cache.FeedPageCache
import io.element.android.libraries.feed.test.FakeFeedAnswerStore
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import io.element.android.libraries.agentplatform.api.model.FeedPage as WirePage

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultFeedServiceTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val emptyPage = AgentPlatformResult.Success(WirePage(items = emptyList()))

    @Test
    fun `a read nobody asked for waits out the read window once`() = runTest {
        val answers = ArrayDeque(listOf(rateLimited(retryAfter = 3), emptyPage))
        val service = createService(FakeFeedApi(getLatestResult = { _, _ -> answers.removeFirst() }))
        val result = service.latest(cursor = "c", asked = false)
        assertThat(result).isInstanceOf(FeedResult.Success::class.java)
        assertThat(answers).isEmpty()
        assertThat(currentTime).isAtLeast(3_000)
    }

    @Test
    fun `a read nobody asked for gives up after its one retry, without the page`() = runTest {
        var calls = 0
        val service = createService(FakeFeedApi(getNoticesResult = { _, _ ->
            calls++
            rateLimited(retryAfter = null)
        }))
        assertThat(service.notices(cursor = null, limit = 1, asked = false)).isEqualTo(FeedResult.Failure(FeedError.RateLimited(null)))
        assertThat(calls).isEqualTo(2)
        // 5 s without a Retry-After.
        assertThat(currentTime).isAtLeast(5_000)
    }

    @Test
    fun `a read the person asked for says slow down at once`() = runTest {
        var calls = 0
        val service = createService(FakeFeedApi(getLatestResult = { _, _ ->
            calls++
            rateLimited(retryAfter = 3)
        }))
        assertThat(service.latest(cursor = null, asked = true)).isEqualTo(FeedResult.Failure(FeedError.RateLimited(3.seconds)))
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `the first page of Latest waits out one temporary outage, asked or not, and no other page does`() = runTest {
        var calls = 0
        val service = createService(FakeFeedApi(getLatestResult = { _, _ ->
            calls++
            temporarilyUnavailable()
        }))
        assertThat(service.latest(cursor = null, asked = true)).isEqualTo(FeedResult.Failure(FeedError.TemporarilyUnavailable(2.seconds)))
        assertThat(calls).isEqualTo(2)
        calls = 0
        service.latest(cursor = "c", asked = false)
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `a post is sent once, with its key and no media`() = runTest {
        val sent = mutableListOf<CreateFeedPostRequest>()
        val service = createService(FakeFeedApi(createPostResult = {
            sent += it
            rateLimited(retryAfter = 1)
        }))
        assertThat(service.createPost("hello", "k1")).isEqualTo(FeedResult.Failure(FeedError.RateLimited(1.seconds)))
        assertThat(sent).hasSize(1)
        assertThat(sent.single().idempotencyKey).isEqualTo("k1")
        assertThat(sent.single().content.mediaIds).isEmpty()
    }

    @Test
    fun `a second report of the same thing answers the open one`() = runTest {
        val receipt = FeedReportReceipt(deadlineAt = Instant.parse("2026-11-26T10:00:00Z"), reportId = "r")
        val statuses = ArrayDeque(listOf(201, 200))
        val service = createService(FakeFeedApi(reportPostResult = { _, _ -> AgentPlatformResult.Success(receipt, statuses.removeFirst()) }))
        assertThat(service.report(FeedReportTarget.Post("p"), FeedReportReason.Spam, null).getOrNull()?.isExisting).isFalse()
        assertThat(service.report(FeedReportTarget.Post("p"), FeedReportReason.Spam, null).getOrNull()?.isExisting).isTrue()
    }

    @Test
    fun `a 400 without a cursor on a lookup is nothing there, with one a fresh start`() = runTest {
        val service = createService(
            FakeFeedApi(listAuthorPostsResult = { _, _, _ -> AgentPlatformResult.Failure(AgentPlatformError.Http(400)) })
        )
        assertThat(service.authorPosts("@a:s", cursor = null, asked = false)).isEqualTo(FeedResult.Failure(FeedError.NotFound))
        assertThat(service.authorPosts("@a:s", cursor = "c", asked = false)).isEqualTo(FeedResult.Failure(FeedError.InvalidCursor))
    }

    @Test
    fun `only a first page of Latest that was read is kept`() = runTest {
        val answers = ArrayDeque(
            listOf(
                AgentPlatformResult.Success(WirePage(items = emptyList(), nextCursor = "first")),
                AgentPlatformResult.Success(WirePage(items = emptyList(), nextCursor = "later")),
                rateLimited(retryAfter = 0),
            )
        )
        val service = createService(FakeFeedApi(getLatestResult = { _, _ -> answers.removeFirst() }))
        assertThat(service.cachedFirstPage()).isNull()
        service.latest(cursor = null, asked = true)
        service.latest(cursor = "first", asked = true)
        service.latest(cursor = null, asked = true)
        assertThat(service.cachedFirstPage()?.nextCursor).isEqualTo("first")
    }

    @Test
    fun `the Feed tab's first page is the feed's answer for the settings, a page meaning on and the feed's off off`() = runTest {
        val results = ArrayDeque(
            listOf(
                AgentPlatformResult.Success(WirePage(items = emptyList(), nextCursor = "first")),
                AgentPlatformResult.Success(WirePage(items = emptyList(), nextCursor = "later")),
                AgentPlatformResult.Failure(AgentPlatformError.Http(500, problem = null, retryAfter = null)),
                AgentPlatformResult.Failure(AgentPlatformError.Http(404, ProblemDetails(type = "/errors/feed-unavailable"), retryAfter = null)),
            )
        )
        val answers = FakeFeedAnswerStore()
        val service = createService(FakeFeedApi(getLatestResult = { _, _ -> results.removeFirst() }), answers)
        service.latest(cursor = null, asked = true)
        // A later page, and a failure, say nothing of whether the feed is on
        service.latest(cursor = "first", asked = true)
        service.latest(cursor = null, asked = true)
        assertThat(answers.kept).containsExactly(true)
        service.latest(cursor = null, asked = true)
        assertThat(answers.kept).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a page kept by another build is none`() = runTest {
        File(directory.root, "spiral-feed-latest.json").writeText("""{"posts":"not ours"}""")
        assertThat(createService(FakeFeedApi()).cachedFirstPage()).isNull()
    }

    private fun TestScope.createService(feed: FakeFeedApi, answers: FakeFeedAnswerStore = FakeFeedAnswerStore()) = DefaultFeedService(
        client = FakeAgentPlatformClient(feed = feed),
        pageCache = FeedPageCache({ directory.root }, Json { ignoreUnknownKeys = true }),
        answers = answers,
        dispatchers = testCoroutineDispatchers(),
    )

    private fun rateLimited(retryAfter: Int?) =
        AgentPlatformResult.Failure(AgentPlatformError.Http(429, problem = null, retryAfter = retryAfter?.seconds))

    private fun temporarilyUnavailable() = AgentPlatformResult.Failure(
        AgentPlatformError.Http(503, ProblemDetails(type = "/errors/feed-temporarily-unavailable"), retryAfter = 2.seconds)
    )
}
