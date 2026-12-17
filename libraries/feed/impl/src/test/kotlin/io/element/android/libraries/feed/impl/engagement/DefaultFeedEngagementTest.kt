/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.engagement

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.FeedEngagementMessage
import io.element.android.libraries.feed.api.FeedEngagementResult
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.impl.store.DefaultFeedStore
import io.element.android.libraries.feed.test.FakeFeedCoreFactory
import io.element.android.libraries.feed.test.FakeFeedDraftStore
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.platformsync.test.CoreDelivery
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultFeedEngagementTest {
    @Test
    fun `a like shows at once, is sent once per tap, and ends with the server's count`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedPostLikes>>()
        val sent = mutableListOf<Boolean>()
        val (store, engagement) = create(FakeFeedService(setLikedResult = { _, liked ->
            sent += liked
            answer.await()
        }))
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1", likes = 4)), nextCursor = null)

        val tap = async { engagement.toggleLike("p1") }
        runCurrent()
        assertThat(store.shown("p1").likes).isEqualTo(FeedPostLikes(5, isLiked = true))
        // A second tap while it is on its way does nothing.
        assertThat(engagement.toggleLike("p1")).isEqualTo(FeedEngagementResult.Ignored)

        answer.complete(FeedResult.Success(FeedPostLikes(7, isLiked = true)))
        assertThat(tap.await()).isEqualTo(FeedEngagementResult.Done(message = null))
        assertThat(store.shown("p1").likes).isEqualTo(FeedPostLikes(7, isLiked = true))
        assertThat(sent).containsExactly(true)
    }

    @Test
    fun `a refused like is undone, with the words for the server's answer`() = runTest {
        listOf(
            Triple(FeedError.RateLimited(null), false, FeedEngagementMessage.LikeRateLimited),
            Triple(FeedError.NotFound, false, FeedEngagementMessage.PostNotAvailable),
            Triple(FeedError.Server(500), false, FeedEngagementMessage.LikeFailed),
            Triple(FeedError.Transport, true, FeedEngagementMessage.UnlikeFailed),
        ).forEach { (error, wasLiked, message) ->
            val (store, engagement) = create(FakeFeedService(setLikedResult = { _, _ -> FeedResult.Failure(error) }))
            store.setPage(FeedListId.Latest, listOf(aFeedPost("p1", likes = 1, isLiked = wasLiked)), nextCursor = null)
            assertThat(engagement.toggleLike("p1")).isEqualTo(FeedEngagementResult.Refused(error, message))
            assertThat(store.shown("p1").likes).isEqualTo(FeedPostLikes(1, wasLiked))
        }
    }

    @Test
    fun `an unlike never counts below zero, and a post that isn't visible can't be liked`() = runTest {
        val (store, engagement) = create(FakeFeedService(setLikedResult = { _, _ -> CompletableDeferred<FeedResult<FeedPostLikes>>().await() }))
        store.upsertPosts(listOf(aFeedPost("p1", likes = 0, isLiked = true), aFeedPost("p2", state = FeedPostState.Held, isAuthor = true)))
        backgroundScope.async { engagement.toggleLike("p1") }
        runCurrent()
        assertThat(store.shown("p1").likes).isEqualTo(FeedPostLikes(0, isLiked = false))
        assertThat(engagement.toggleLike("p2")).isEqualTo(FeedEngagementResult.Ignored)
        assertThat(engagement.toggleLike("unknown")).isEqualTo(FeedEngagementResult.Ignored)
    }

    @Test
    fun `a hide waits for the server, and is sent once per tap`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        var sent = 0
        val (store, engagement) = create(FakeFeedService(setHiddenResult = { _, _ ->
            sent++
            answer.await()
        }))
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p2"), aFeedPost("p1")), nextCursor = null)
        val tap = async { engagement.setHidden("p1", isHidden = true) }
        runCurrent()
        assertThat(store.list(FeedListId.Latest).first()!!.posts.map { it.id }).containsExactly("p2", "p1").inOrder()
        assertThat(engagement.setHidden("p1", isHidden = true)).isEqualTo(FeedEngagementResult.Ignored)
        answer.complete(FeedResult.Success(Unit))
        assertThat(tap.await()).isEqualTo(FeedEngagementResult.Done(FeedEngagementMessage.Hidden))
        assertThat(store.list(FeedListId.Latest).first()!!.posts.map { it.id }).containsExactly("p2")
        assertThat(sent).isEqualTo(1)
    }

    @Test
    fun `a refused hide changes nothing`() = runTest {
        val (store, engagement) = create(FakeFeedService(setHiddenResult = { _, _ -> FeedResult.Failure(FeedError.Server(503)) }))
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)
        assertThat(engagement.setHidden("p1", isHidden = true))
            .isEqualTo(FeedEngagementResult.Refused(FeedError.Server(503), FeedEngagementMessage.HideFailed))
        assertThat(store.list(FeedListId.Latest).first()!!.posts.map { it.id }).containsExactly("p1")
    }

    @Test
    fun `a like left by its screen mid-request still ends, and the next tap is sent`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedPostLikes>>()
        val answers = ArrayDeque(listOf(answer))
        val sent = mutableListOf<Boolean>()
        val (store, engagement) = create(
            FakeFeedService(setLikedResult = { _, liked ->
                sent += liked
                answers.removeFirstOrNull()?.await() ?: FeedResult.Success(FeedPostLikes(4, false))
            })
        )
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1", likes = 4)), nextCursor = null)

        val screen = CoroutineScope(coroutineContext + Job())
        screen.launch { engagement.toggleLike("p1") }
        runCurrent()
        screen.cancel()
        runCurrent()
        answer.complete(FeedResult.Success(FeedPostLikes(5, isLiked = true)))
        runCurrent()
        assertThat(store.shown("p1").likes).isEqualTo(FeedPostLikes(5, isLiked = true))

        assertThat(engagement.toggleLike("p1")).isEqualTo(FeedEngagementResult.Done(message = null))
        assertThat(sent).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a like whose request is cancelled shows what it did before, and the next tap is sent`() = runTest {
        var calls = 0
        val (store, engagement) = create(
            FakeFeedService(setLikedResult = { _, _ -> if (calls++ == 0) throw CancellationException("gone") else FeedResult.Success(FeedPostLikes(3, true)) })
        )
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1", likes = 2)), nextCursor = null)
        // The cancellation reaches the caller, as any would.
        try {
            engagement.toggleLike("p1")
            fail("no cancellation")
        } catch (expected: CancellationException) {
            assertThat(expected.message).isEqualTo("gone")
        }
        runCurrent()
        assertThat(store.shown("p1").likes).isEqualTo(FeedPostLikes(2, isLiked = false))
        assertThat(engagement.toggleLike("p1")).isEqualTo(FeedEngagementResult.Done(message = null))
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `a hide the server took shows though its screen left`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        val (store, engagement) = create(FakeFeedService(setHiddenResult = { _, _ -> answer.await() }))
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p2"), aFeedPost("p1")), nextCursor = null)
        val screen = CoroutineScope(coroutineContext + Job())
        screen.launch { engagement.setHidden("p1", isHidden = true) }
        runCurrent()
        screen.cancel()
        answer.complete(FeedResult.Success(Unit))
        runCurrent()
        assertThat(store.list(FeedListId.Latest).first()!!.posts.map { it.id }).containsExactly("p2")
    }

    private fun TestScope.create(service: FakeFeedService): Pair<DefaultFeedStore, DefaultFeedEngagement> {
        val store = DefaultFeedStore(
            sessionCoroutineScope = backgroundScope,
            dispatchers = testCoroutineDispatchers(),
            service = service,
            drafts = FakeFeedDraftStore(),
            // After the step, on the test's dispatcher, as the SDK's core hands them from a thread of its own
            coreFactory = FakeFeedCoreFactory(CoreDelivery(CoreDelivery.OnDispatcher().apply { dispatcher = StandardTestDispatcher(testScheduler) })),
        )
        return store to DefaultFeedEngagement(store, service, sessionCoroutineScope = backgroundScope)
    }

    private suspend fun DefaultFeedStore.shown(id: String): FeedPost = (post(id).first() as FeedPostEntry.Held).post

    private val FeedPost.likes get() = FeedPostLikes(counts.likes, isLiked)
}
