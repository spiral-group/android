/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

import io.element.android.libraries.feed.api.FeedCommentList
import io.element.android.libraries.feed.api.FeedList
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedReread
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.PendingComment
import io.element.android.libraries.feed.api.PendingPost
import io.element.android.libraries.feed.api.core.FeedLikeOutcome
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * A store for presenters' tests: lists, posts and counts are what the test or the calls set, with none of the merge rules (those are the
 * real store's, tested there). Sends answer what the lambdas say; every call that changes something is in [calls].
 */
class FakeFeedStore(
    private val publishResult: suspend (String, String) -> FeedResult<FeedPost> = { _, _ -> lambdaError() },
    private val retryPostResult: suspend (String) -> FeedResult<FeedPost>? = { lambdaError() },
    private val sendCommentResult: suspend (String, String, FeedComment?, String) -> FeedResult<FeedComment> = { _, _, _, _ -> lambdaError() },
    private val retryCommentResult: suspend (String) -> FeedResult<FeedComment>? = { lambdaError() },
    /** The key a refused post's edit goes under: by default its own, as for a key never sent. */
    private val revisePendingPostResult: (String, String) -> String = { key, _ -> key },
    private val restorePendingPostResult: (String, String, String) -> Boolean = { _, _, _ -> true },
    private val beginLikeResult: (String) -> Boolean = { true },
) : FeedStore {
    val lists = MutableStateFlow<Map<FeedListId, FeedList>>(emptyMap())
    val posts = MutableStateFlow<Map<String, FeedPostEntry>>(emptyMap())
    val commentLists = MutableStateFlow<Map<String, FeedCommentList>>(emptyMap())
    val pendingCommentLists = MutableStateFlow<Map<String, ImmutableList<PendingComment>>>(emptyMap())
    val calls = mutableListOf<String>()

    /** What [show] was given, by list: a test calls it as the store would. */
    val rereads = mutableMapOf<FeedListId, suspend () -> FeedReread>()

    override val pendingPosts = MutableStateFlow<ImmutableList<PendingPost>>(persistentListOf())
    override val sentPostKeys = MutableStateFlow<ImmutableMap<String, String>>(persistentMapOf())
    override val newPostCount = MutableStateFlow(0)
    override val activityUnread = MutableStateFlow<Int?>(null)
    override val noticesUnread = MutableStateFlow<Int?>(null)
    override val syncLine: StateFlow<SyncLine?> = MutableStateFlow(null)
    override val badge: Flow<Int?> = combine(activityUnread, noticesUnread) { activity, notices ->
        if (activity == null && notices == null) null else (activity ?: 0) + (notices ?: 0)
    }

    override fun list(id: FeedListId): Flow<FeedList?> = lists.map { it[id] }

    override fun post(id: String): Flow<FeedPostEntry> = posts.map { it[id] ?: FeedPostEntry.NotHeld }

    override fun comments(postId: String): Flow<FeedCommentList?> = commentLists.map { it[postId] }

    override fun pendingComments(postId: String): Flow<ImmutableList<PendingComment>> =
        pendingCommentLists.map { it[postId] ?: persistentListOf() }

    override fun setPage(id: FeedListId, posts: List<FeedPost>, nextCursor: String?) {
        calls += "setPage $id"
        upsertPosts(posts)
        lists.value += id to FeedList(posts.toImmutableList(), nextCursor, isStale = false)
    }

    override fun appendPage(id: FeedListId, posts: List<FeedPost>, nextCursor: String?): Int {
        calls += "appendPage $id"
        val held = lists.value[id]?.posts.orEmpty()
        val added = posts.filterNot { post -> held.any { it.id == post.id } }
        upsertPosts(added)
        lists.value += id to FeedList((held + added).toImmutableList(), nextCursor, isStale = false)
        return added.size
    }

    override fun setList(id: FeedListId, ids: List<String>, nextCursor: String?) {
        calls += "setList $id"
        val held = posts.value
        lists.value += id to FeedList(ids.mapNotNull { (held[it] as? FeedPostEntry.Held)?.post }.toImmutableList(), nextCursor, isStale = false)
    }

    override fun upsertPosts(posts: List<FeedPost>) {
        this.posts.value += posts.associate { it.id to FeedPostEntry.Held(it) }
    }

    override fun setComments(postId: String, comments: List<FeedComment>, nextCursor: String?) {
        calls += "setComments $postId"
        commentLists.value += postId to FeedCommentList(comments.toImmutableList(), nextCursor)
    }

    override fun appendComments(postId: String, comments: List<FeedComment>, nextCursor: String?): Int {
        calls += "appendComments $postId"
        val held = commentLists.value[postId]?.comments.orEmpty()
        val added = comments.filterNot { comment -> held.any { it.id == comment.id } }
        commentLists.value += postId to FeedCommentList((held + added).toImmutableList(), nextCursor)
        return added.size
    }

    override fun setUnread(activity: Int?, notices: Int?) {
        activity?.let { activityUnread.value = it }
        notices?.let { noticesUnread.value = it }
    }

    override fun addNewPosts(ids: List<String>) {
        newPostCount.value = (newPostCount.value + ids.size).coerceAtMost(NEW_POSTS_CAP)
    }

    override fun clearNewPosts() {
        newPostCount.value = 0
    }

    override fun show(list: FeedListId, reread: suspend () -> FeedReread): AutoCloseable {
        calls += "show $list"
        rereads[list] = reread
        return AutoCloseable {
            calls += "stopShowing $list"
            rereads -= list
        }
    }

    override fun showPost(id: String): AutoCloseable {
        calls += "showPost $id"
        return AutoCloseable { calls += "stopShowingPost $id" }
    }

    override fun beginLike(id: String): Boolean = beginLikeResult(id).also { calls += "beginLike $id" }

    override fun setLikes(id: String, likes: FeedPostLikes) {
        calls += "setLikes $id ${likes.likes} ${likes.isLiked}"
        val post = (posts.value[id] as? FeedPostEntry.Held)?.post ?: return
        upsertPosts(listOf(post.copy(counts = post.counts.copy(likes = likes.likes), isLiked = likes.isLiked)))
    }

    override fun endLike(id: String, outcome: FeedLikeOutcome) {
        calls += "endLike $id $outcome"
    }

    override fun setHidden(id: String, isHidden: Boolean) {
        calls += "setHidden $id $isHidden"
    }

    override fun removePost(id: String) {
        calls += "removePost $id"
        posts.value += id to FeedPostEntry.Gone
    }

    override fun removeComment(id: String, postId: String) {
        calls += "removeComment $id"
    }

    override suspend fun publish(text: String, key: String) = publishResult(text, key)

    override suspend fun retryPost(key: String) = retryPostResult(key)

    override fun discardPost(key: String) {
        calls += "discardPost $key"
    }

    /** The row moves to the key [revisePendingPostResult] gives, with the text, as the real store's does. */
    override fun revisePendingPost(key: String, text: String): String =
        revisePendingPostResult(key, text).also { revised ->
            calls += "revisePendingPost $key $text -> $revised"
            pendingPosts.value = pendingPosts.value.map { if (it.key == key) it.copy(key = revised, text = text) else it }.toImmutableList()
        }

    override fun restorePendingPost(originalKey: String, originalText: String, from: String): Boolean =
        restorePendingPostResult(originalKey, originalText, from).also { isRestored ->
            calls += "restorePendingPost $originalKey $originalText from $from -> $isRestored"
            if (isRestored) {
                pendingPosts.value = pendingPosts.value.map { if (it.key == from) it.copy(key = originalKey, text = originalText) else it }.toImmutableList()
            }
        }

    override suspend fun sendComment(postId: String, text: String, replyTo: FeedComment?, key: String) =
        sendCommentResult(postId, text, replyTo, key)

    override suspend fun retryComment(key: String) = retryCommentResult(key)

    override fun discardComment(key: String) {
        calls += "discardComment $key"
    }

    private companion object {
        const val NEW_POSTS_CAP = 99
    }
}
