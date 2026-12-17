/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.core

import io.element.android.libraries.platformsync.api.SyncLine

/** Names a request, so that its answer finds it. */
@JvmInline
value class FeedTicket(val value: Long)

/** The app's own name of why something failed. Never a message, an id or a text of a person's. */
@JvmInline
value class FeedFailureCode(val name: String) {
    companion object {
        /** An earlier text was made with the key. */
        val IdempotencyKeyReused = FeedFailureCode("idempotency_key_reused")
    }
}

/** A list the person can have on screen. Ids of posts are lower-case. */
sealed interface FeedListId {
    data object Latest : FeedListId

    /** The person's own posts in every state. */
    data object OwnPosts : FeedListId

    data class Author(val userId: String) : FeedListId

    data class Comments(val postId: String) : FeedListId

    data class Likers(val postId: String) : FeedListId

    data object Activity : FeedListId

    /** The moderation's. */
    data object Notices : FeedListId
}

/** What the bell counts. It is read with its list when that shows, else on its own. */
enum class FeedBadge(val list: FeedListId) {
    Activity(FeedListId.Activity),
    Notices(FeedListId.Notices),
}

enum class FeedPostState {
    Visible,
    Held,
    HiddenAuthor,
    Removed,

    /** Not available, also any state newer than this build. */
    Gone,
}

data class FeedPostCounts(val likes: Long, val comments: Long, val shares: Long)

/** The person's like and the number of likes. */
data class FeedPostLikes(val likes: Long, val isLiked: Boolean)

/** What merges of a post. */
data class FeedPostValues(
    val id: String,
    val authorId: String,
    val isAuthor: Boolean,
    val state: FeedPostState,
    val counts: FeedPostCounts,
    val isLiked: Boolean,
    val isHidden: Boolean,
) {
    val likes: FeedPostLikes get() = FeedPostLikes(counts.likes, isLiked)

    fun withLikes(likes: FeedPostLikes) = copy(counts = counts.copy(likes = likes.likes), isLiked = likes.isLiked)
}

/** What merges of a comment. */
data class FeedCommentValues(
    val id: String,
    /** Anyone sees it, so it counts on the post. */
    val isVisible: Boolean,
    /** The comment it replies to. */
    val replyTo: String?,
)

data class FeedListValues(val ids: List<String>, val nextCursor: String?)

/** Where something the person sent stands. */
sealed interface FeedDelivery {
    data object Sending : FeedDelivery

    /** It stays on screen with Retry. */
    data class Failed(val code: FeedFailureCode) : FeedDelivery
}

/** Its key is the idempotency key, which is the composer's draft key. */
data class PendingFeedPost(val key: String, val delivery: FeedDelivery)

/** Its key is the idempotency key. */
data class PendingFeedComment(val key: String, val postId: String, val delivery: FeedDelivery)

sealed interface FeedListAnswer {
    /** What the list holds now, with the posts and the comments that were read for it. */
    data class Read(
        val list: FeedListValues,
        val posts: List<FeedPostValues> = emptyList(),
        val comments: List<FeedCommentValues> = emptyList(),
        /** Posts above the top of Latest that don't move it: for the pill. */
        val newPosts: List<String> = emptyList(),
    ) : FeedListAnswer

    /** Read, and the list stays as it is. */
    data object Kept : FeedListAnswer

    data object Failed : FeedListAnswer
}

sealed interface FeedPostAnswer {
    data class Read(val post: FeedPostValues) : FeedPostAnswer

    /** Not there for this viewer. */
    data object NotFound : FeedPostAnswer

    data object Failed : FeedPostAnswer
}

sealed interface FeedCreatePostAnswer {
    data class Made(val post: FeedPostValues) : FeedCreatePostAnswer

    /** An earlier text was made with the key; this one is sent with [newKey] from now on. */
    data class KeyReused(val newKey: String) : FeedCreatePostAnswer

    data class Failed(val code: FeedFailureCode) : FeedCreatePostAnswer
}

sealed interface FeedCreateCommentAnswer {
    data class Made(val comment: FeedCommentValues) : FeedCreateCommentAnswer

    data class Failed(val code: FeedFailureCode) : FeedCreateCommentAnswer
}

sealed interface FeedLikeOutcome {
    data class Answered(val likes: FeedPostLikes) : FeedLikeOutcome

    /** Back to [rollback], what was shown before it. */
    data class Refused(val rollback: FeedPostLikes) : FeedLikeOutcome
}

/** Every ticket is answered once, whatever came of the request. */
sealed interface FeedEffect {
    /** Then [FeedCore.finishList]. */
    data class ReadList(val list: FeedListId, val ticket: FeedTicket) : FeedEffect

    /** Then [FeedCore.finishPost]. */
    data class ReadPost(val postId: String, val ticket: FeedTicket) : FeedEffect

    /** Then [FeedCore.finishBadge]. */
    data class ReadBadge(val badge: FeedBadge, val ticket: FeedTicket) : FeedEffect

    /** Send the post with this key, then [FeedCore.finishCreatePost]. */
    data class CreatePost(val key: String, val ticket: FeedTicket) : FeedEffect

    /** Send the comment with this key, then [FeedCore.finishCreateComment]. */
    data class CreateComment(val key: String, val postId: String, val ticket: FeedTicket) : FeedEffect

    /** Save the text that had [previousKey] as the draft with [key]. */
    data class SaveDraft(val key: String, val previousKey: String) : FeedEffect

    /** Delete the draft, if it is the one with this key. */
    data class DeleteDraft(val key: String) : FeedEffect
}

/** What a store follows of the core, to learn of a change that no call of its own made (the stream's). */
sealed interface FeedCoreView {
    data class List(val list: FeedListId) : FeedCoreView

    /** One post's values. */
    data class Post(val id: String) : FeedCoreView

    /** What the person sent that is on its way. */
    data object Pending : FeedCoreView

    /** The pill's count. */
    data object NewPosts : FeedCoreView

    /** The line at the top. */
    data object Status : FeedCoreView
}

/**
 * The feed's merge rules (W4 § 5), the SDK's platform sync's (R1): what was read of posts, lists and comments, the person's own confirmed
 * actions since, what the stream said, and what they sent that the server has not answered. Content is not here; it must be written
 * before the values that name it.
 *
 * Every call is one quick step; what it asks for goes to the sink of [FeedCoreFactory.create], in the order of the steps. No call may come
 * from inside another's callback (the list's answer). One is for one session: never use it, or a ticket of it, for another.
 */
interface FeedCore {
    /** The line at the top of the feed's screens. */
    fun status(): SyncLine?

    /**
     * [onChange] runs once at once and after each change of [view], off the core's steps, until the handle is closed. It must be quick and
     * must not call the core.
     */
    fun watch(view: FeedCoreView, onChange: () -> Unit): AutoCloseable

    fun post(id: String): FeedPostValues?

    fun comment(id: String): FeedCommentValues?

    /** `null` before it was read. */
    fun list(list: FeedListId): FeedListValues?

    /** Newest first. */
    fun pendingPosts(): List<PendingFeedPost>

    /** Of every post, oldest first. */
    fun pendingComments(): List<PendingFeedComment>

    /** What the pill shows: at most 99. */
    fun newPostCount(): Int

    /** It is read again when it shows. */
    fun isStale(list: FeedListId): Boolean

    /** As a read gave them. The person's own actions since win, and a like on its way keeps what the app shows for it. */
    fun upsert(posts: List<FeedPostValues>)

    fun upsertComments(comments: List<FeedCommentValues>)

    /** As it was read, without what may not be in it. A post that isn't held stays. [posts] are upserted before, in the same step. */
    fun setList(list: FeedListId, values: FeedListValues, posts: List<FeedPostValues> = emptyList())

    /** Posts read above the top of Latest that don't move it: for the pill. */
    fun addNewPosts(ids: List<String>)

    /** The pill was tapped, or Latest was read from its top. */
    fun clearNewPosts()

    /** A screen shows it: what went stale off screen is read now. [owner] is a number the store counts up. */
    fun showList(list: FeedListId, owner: Long)

    fun stopShowingList(list: FeedListId, owner: Long)

    /** A screen shows the post on its own. */
    fun showPost(postId: String, owner: Long)

    fun stopShowingPost(postId: String, owner: Long)

    /** A list's read ended. [answer] runs inside the step with what the list holds, so nothing that came meanwhile is lost. */
    fun finishList(ticket: FeedTicket, answer: (held: FeedListValues?) -> FeedListAnswer)

    fun finishPost(ticket: FeedTicket, answer: FeedPostAnswer)

    fun finishBadge(ticket: FeedTicket, isRead: Boolean)

    /** `false` when a like of the post is on its way already. */
    fun beginLike(postId: String): Boolean

    /** The like as the app shows it before the server's answer. */
    fun setLikes(postId: String, likes: FeedPostLikes)

    fun endLike(postId: String, outcome: FeedLikeOutcome)

    /** The person hid the post, or shows it again, and the server said yes. */
    fun setHidden(postId: String, isHidden: Boolean)

    /** The person deleted their post. */
    fun removePost(postId: String)

    /** The person publishes a post, or sends one again. */
    fun publish(key: String)

    /** With the same key, so the server answers the post it may have made. `false` when there is nothing to retry. */
    fun retryPost(key: String): Boolean

    /** `false` when it is being sent, or isn't there. */
    fun discardPost(key: String): Boolean

    /**
     * The person changed the text of a failed post: the key the text is under from now on. [newKey] (a fresh one) when the old key was sent,
     * and then Latest and the own posts are read again, as the old text may be on the server; a key never sent stays. A row on its way, or
     * none, keeps [key]. If the draft holds [key], the app moves it to the returned key itself, at once (no effect does).
     */
    fun revisePost(key: String, newKey: String): String

    /** The edit of a failed post was given up: the row under [from] goes back under [original]. `false` when it is gone or on its way. */
    fun restorePost(original: String, from: String): Boolean

    fun finishCreatePost(ticket: FeedTicket, answer: FeedCreatePostAnswer)

    /** The person sends a comment, or sends one again. */
    fun sendComment(key: String, postId: String)

    /** As [retryPost]. */
    fun retryComment(key: String): Boolean

    /** As [discardPost]. */
    fun discardComment(key: String): Boolean

    fun finishCreateComment(ticket: FeedTicket, answer: FeedCreateCommentAnswer)

    /** The person deleted a comment; replies to it lose what they reply to. */
    fun removeComment(commentId: String, postId: String)
}

/**
 * A core of nothing read, nothing shown and nothing being sent. The store asks for one each time the session's screens start, so also
 * twice in one session of the Matrix client (an activity made anew), and never goes back to the one before. The SDK's core lives as long
 * as the client, so the factory makes it forget everything first; its tickets and effects of before don't come out of the new one.
 */
fun interface FeedCoreFactory {
    /** [effects] takes what the core asks for, on any thread, during a step or after it. */
    fun create(effects: (List<FeedEffect>) -> Unit): FeedCore
}
