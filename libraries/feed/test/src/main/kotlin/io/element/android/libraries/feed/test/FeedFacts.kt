/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

import io.element.android.libraries.feed.api.core.FeedPostCounts
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.core.FeedPostValues

/** [FakeFeedCore]'s: what was said of a post last, by the person's own confirmed actions. A read that may have started before it must not undo it. */
internal class FeedFacts {
    class Facts {
        var state: FeedPostState? = null
        var isHidden: Boolean? = null
        var counts: FeedPostCounts? = null
            private set
        var isLiked: Boolean? = null
            private set

        /** The clock of the last write, of the counts and of the like. */
        var version = 0L
        var countsVersion = 0L
            private set
        var likedVersion = 0L
            private set

        fun setCounts(counts: FeedPostCounts) {
            this.counts = counts
            countsVersion = version
        }

        fun setLiked(isLiked: Boolean) {
            this.isLiked = isLiked
            likedVersion = version
        }

        /** The like as it was said after [clock], over [likes]. */
        fun likesSaidSince(clock: Long, likes: FeedPostLikes) = FeedPostLikes(
            likes = counts?.takeIf { countsVersion > clock }?.likes ?: likes.likes,
            isLiked = isLiked?.takeIf { likedVersion > clock } ?: likes.isLiked,
        )

        /** Keeps what was said of the like, with when; the rest is a read's [counts]. */
        fun keepLikeOver(counts: FeedPostCounts) {
            state = null
            isHidden = null
            this.counts = this.counts?.let { counts.copy(likes = it.likes) }
        }

        fun applyTo(post: FeedPostValues) = post.copy(
            state = state ?: post.state,
            counts = counts ?: post.counts,
            isLiked = isLiked ?: post.isLiked,
            isHidden = isHidden ?: post.isHidden,
        )
    }

    private val byPost = HashMap<String, Facts>()

    var clock = 0L
        private set

    operator fun get(postId: String): Facts? = byPost[postId]

    fun record(postId: String, write: (Facts) -> Unit) {
        clock += 1
        val facts = byPost.getOrPut(postId) { Facts() }
        // First: the fields written below are stamped with this write.
        facts.version = clock
        write(facts)
    }

    fun remove(postId: String) {
        byPost -= postId
    }

    fun clear() = byPost.clear()
}
