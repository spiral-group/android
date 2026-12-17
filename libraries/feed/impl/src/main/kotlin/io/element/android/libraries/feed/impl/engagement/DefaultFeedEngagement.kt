/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.engagement

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedEngagementMessage
import io.element.android.libraries.feed.api.FeedEngagementResult
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedLikeOutcome
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.core.FeedPostState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import timber.log.Timber

/**
 * W12 § 4: a like shows at once, flips back on refusal, and its answer is the server's count; a hide waits for the server. Each is sent
 * once per tap, and one of each per post at a time; nothing retries by itself. The store's rules decide what wins over the answer.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultFeedEngagement(
    private val store: FeedStore,
    private val service: FeedService,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
) : FeedEngagement {
    private val hidesInFlight = mutableSetOf<String>()

    override suspend fun toggleLike(postId: String): FeedEngagementResult {
        val post = (store.post(postId).first() as? FeedPostEntry.Held)?.post
        if (post == null || post.state != FeedPostState.Visible || !store.beginLike(postId)) return FeedEngagementResult.Ignored
        val before = FeedPostLikes(post.counts.likes, post.isLiked)
        val isLiked = !before.isLiked
        store.setLikes(postId, FeedPostLikes((before.likes + if (isLiked) 1 else -1).coerceAtLeast(0), isLiked))
        // Begun for the screen, ended in the session: leaving the screen mid-request neither keeps the guess nor blocks the next tap.
        return sessionCoroutineScope.async(start = CoroutineStart.ATOMIC) {
            var outcome: FeedLikeOutcome = FeedLikeOutcome.Refused(rollback = before)
            try {
                when (val result = guarded { service.setLiked(postId, isLiked) }) {
                    is FeedResult.Success -> {
                        outcome = FeedLikeOutcome.Answered(result.value)
                        FeedEngagementResult.Done(message = null)
                    }
                    is FeedResult.Failure -> {
                        val message = when (result.error) {
                            is FeedError.RateLimited -> FeedEngagementMessage.LikeRateLimited
                            FeedError.NotFound -> FeedEngagementMessage.PostNotAvailable
                            else -> if (isLiked) FeedEngagementMessage.LikeFailed else FeedEngagementMessage.UnlikeFailed
                        }
                        FeedEngagementResult.Refused(result.error, message)
                    }
                }
            } finally {
                // Also when the request was cancelled: what showed before comes back.
                store.endLike(postId, outcome)
            }
        }.await()
    }

    override suspend fun setHidden(postId: String, isHidden: Boolean): FeedEngagementResult {
        if (!synchronized(hidesInFlight) { hidesInFlight.add(postId) }) return FeedEngagementResult.Ignored
        // A hide the server took is shown, even when the screen that asked is gone.
        return sessionCoroutineScope.async(start = CoroutineStart.ATOMIC) {
            try {
                when (val result = guarded { service.setHidden(postId, isHidden) }) {
                    is FeedResult.Success -> {
                        store.setHidden(postId, isHidden)
                        FeedEngagementResult.Done(message = FeedEngagementMessage.Hidden.takeIf { isHidden })
                    }
                    is FeedResult.Failure -> FeedEngagementResult.Refused(
                        error = result.error,
                        message = if (result.error == FeedError.NotFound) FeedEngagementMessage.PostNotAvailable else FeedEngagementMessage.HideFailed,
                    )
                }
            } finally {
                synchronized(hidesInFlight) { hidesInFlight.remove(postId) }
            }
        }.await()
    }

    /**
     * A request that throws is a failure of its own, never of the session: the work runs in the session's scope. [CoroutineStart.ATOMIC]
     * above starts it even on a scope that is ending, so that its `finally` always runs.
     */
    private suspend fun <T> guarded(call: suspend () -> FeedResult<T>): FeedResult<T> = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.tag("Feed").e("A feed call broke: ${e.javaClass.simpleName}")
        FeedResult.Failure(FeedError.Transport)
    }
}
