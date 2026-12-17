/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api

import androidx.compose.runtime.Immutable
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedLikeOutcome
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** A list as the store holds it: its posts resolved and in order, what may not be in it already taken out. */
@Immutable
data class FeedList(
    val posts: ImmutableList<FeedPost>,
    val nextCursor: String?,
    /** Something changed since it was read: it is read again when it shows. What it holds still shows. */
    val isStale: Boolean,
)

@Immutable
data class FeedCommentList(val comments: ImmutableList<FeedComment>, val nextCursor: String?)

@Immutable
sealed interface FeedPostEntry {
    /** Never read in this session: its screen reads it. */
    data object NotHeld : FeedPostEntry

    data class Held(val post: FeedPost) : FeedPostEntry

    /** Not there for the person any more: "not available". */
    data object Gone : FeedPostEntry
}

/** How a screen's re-read of a list it shows ended. */
enum class FeedReread {
    /** The list was read and written. */
    Read,

    /** The read failed, or a newer one overtook it: the list stays stale and is read when it next shows. */
    Failed,

    /** The screen's scope is gone, so nothing was read: another screen that shows the list is asked. */
    Gone,
}

/** A post the person sent that the server hasn't answered yet, or refused. Its key is the composer's idempotency key. */
@Immutable
data class PendingPost(val key: String, val text: String, val delivery: FeedDelivery, val error: FeedError?)

@Immutable
data class PendingComment(
    val key: String,
    val postId: String,
    val text: String,
    val replyTo: FeedComment?,
    val delivery: FeedDelivery,
    val error: FeedError?,
)

/**
 * The feed of the session (A19-A21 § 3.3, W4 § 5): what was read, the person's own confirmed actions since, and what they sent. Screens
 * hold ids and their own state; posts and comments come from here, so a like, a count or a "gone" shows everywhere at once. Nothing of it
 * is written to the device; it ends with the session's screens.
 *
 * Content is written before the values that name it, so a row is never shown without its text: [setPage] does both in one step.
 */
interface FeedStore {
    /** `null` until it was read. */
    fun list(id: FeedListId): Flow<FeedList?>

    fun post(id: String): Flow<FeedPostEntry>

    /** `null` until they were read. */
    fun comments(postId: String): Flow<FeedCommentList?>

    /** Newest first. */
    val pendingPosts: StateFlow<ImmutableList<PendingPost>>

    /**
     * The key each post the person sent in this session was sent with, by post id: a list keys its row by it, so the row on its way and
     * the post it became are one row that doesn't move. Updated in the same step as the lists, before them.
     */
    val sentPostKeys: StateFlow<ImmutableMap<String, String>>

    /** Oldest first. */
    fun pendingComments(postId: String): Flow<ImmutableList<PendingComment>>

    /** The pill: at most 99. */
    val newPostCount: StateFlow<Int>

    /** `null` until the server counted. */
    val activityUnread: StateFlow<Int?>

    val noticesUnread: StateFlow<Int?>

    /** The bell: both counts together, `null` until either was read. */
    val badge: Flow<Int?>

    /** The line at the top of the feed's screens. */
    val syncLine: StateFlow<SyncLine?>

    /** A first page that replaces the list, with its posts. */
    fun setPage(id: FeedListId, posts: List<FeedPost>, nextCursor: String?)

    /** A next page after what is held; a post held already isn't held twice. Answers the rows that became visible. */
    fun appendPage(id: FeedListId, posts: List<FeedPost>, nextCursor: String?): Int

    /** A list over posts already held, as a reconcile gave it, or of rows its screen keeps (activity, likers, notices). */
    fun setList(id: FeedListId, ids: List<String>, nextCursor: String?)

    fun upsertPosts(posts: List<FeedPost>)

    /** A post's first page of comments, replacing what was held. */
    fun setComments(postId: String, comments: List<FeedComment>, nextCursor: String?)

    /** Answers the rows that became visible. */
    fun appendComments(postId: String, comments: List<FeedComment>, nextCursor: String?): Int

    /** Either count, as a page or the seen mark answered it; `null` leaves that one. */
    fun setUnread(activity: Int?, notices: Int?)

    /** Posts above the top of Latest that don't move it: for the pill. */
    fun addNewPosts(ids: List<String>)

    fun clearNewPosts()

    /** While a screen shows the list: what goes stale is read again through [reread], once at a time. Close it when the screen goes. */
    fun show(list: FeedListId, reread: suspend () -> FeedReread): AutoCloseable

    /** While a screen shows the post on its own. */
    fun showPost(id: String): AutoCloseable

    /** `false` when a like of the post is on its way already: the tap does nothing. */
    fun beginLike(id: String): Boolean

    fun setLikes(id: String, likes: FeedPostLikes)

    fun endLike(id: String, outcome: FeedLikeOutcome)

    /** After the server said yes. */
    fun setHidden(id: String, isHidden: Boolean)

    /** The person deleted their post, and the server said yes. */
    fun removePost(id: String)

    fun removeComment(id: String, postId: String)

    /**
     * Sends the post with [key], once: a second call while it is on its way waits for the same answer. It runs in the session, so leaving
     * the composer doesn't stop it. On [FeedError.IdempotencyKeyReused] the pending post and the draft move to a new key.
     */
    suspend fun publish(text: String, key: String): FeedResult<FeedPost>

    /** Sends a refused post again with its key and text; `null` when there is nothing to retry. Nothing retries by itself. */
    suspend fun retryPost(key: String): FeedResult<FeedPost>?

    /** Not while it is on its way. Deletes the draft with its key. */
    fun discardPost(key: String)

    /**
     * A refused post edited in the composer: the row takes [text], so its Retry sends what the person sees. Returns the key the text is
     * under from now on, which the SDK's rules decide (`revise_post`): a new one when the old key was sent, and then Latest and the own posts
     * are read again, as the old text may be on the server; the same one for a key never sent or the same text. A draft held under the old
     * key moves with it. A row that isn't a refused one keeps [key].
     */
    fun revisePendingPost(key: String, text: String): String

    /**
     * The edit given up (Discard, or the text cleared): the row under [from] goes back under [originalKey] with [originalText], so the
     * discarded text is never left to Retry. `false` when the row is gone or on its way.
     */
    fun restorePendingPost(originalKey: String, originalText: String, from: String): Boolean

    /** As [publish], for a comment. */
    suspend fun sendComment(postId: String, text: String, replyTo: FeedComment?, key: String): FeedResult<FeedComment>

    suspend fun retryComment(key: String): FeedResult<FeedComment>?

    fun discardComment(key: String)
}
