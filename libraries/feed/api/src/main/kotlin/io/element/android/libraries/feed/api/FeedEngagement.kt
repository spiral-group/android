/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api

import io.element.android.libraries.feed.api.model.FeedDraft

/**
 * A like and a hide (W12 § 4): the one place that calls [FeedStore.beginLike] and [FeedStore.endLike]. A like shows at once and is undone
 * on refusal; a hide waits for the server. One of each per post at a time: a second tap while one is on its way does nothing.
 */
interface FeedEngagement {
    suspend fun toggleLike(postId: String): FeedEngagementResult

    suspend fun setHidden(postId: String, isHidden: Boolean): FeedEngagementResult
}

sealed interface FeedEngagementResult {
    /** [message] is the snackbar's, if any. */
    data class Done(val message: FeedEngagementMessage?) : FeedEngagementResult

    /** One is on its way already, or the post can't be liked: nothing was sent. */
    data object Ignored : FeedEngagementResult

    /** The server refused; what showed before is back. */
    data class Refused(val error: FeedError, val message: FeedEngagementMessage) : FeedEngagementResult
}

/** The snackbar after a like or a hide, by the server's answer. */
enum class FeedEngagementMessage {
    /** `screen_feed_like_rate_limited`. */
    LikeRateLimited,

    /** `screen_feed_post_not_available_title`. */
    PostNotAvailable,

    /** `screen_feed_like_failed`. */
    LikeFailed,

    /** `screen_feed_unlike_failed`. */
    UnlikeFailed,

    /** `screen_feed_hidden`. */
    Hidden,

    /** `screen_feed_hide_failed`. */
    HideFailed,
}

/** The composer's draft: one per account, in the session's cache directory, which sign-out deletes. */
interface FeedDraftStore {
    fun read(): FeedDraft?

    /** A blank text deletes it. */
    fun write(draft: FeedDraft)

    /** Only if it is the one with [key]. */
    fun delete(key: String)

    /** The draft with [from] now has [to]: a post refused for a reused key is sent with a new one. */
    fun rekey(from: String, to: String)
}
