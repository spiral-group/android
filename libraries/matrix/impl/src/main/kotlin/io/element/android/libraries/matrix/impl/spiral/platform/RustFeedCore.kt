/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.platform

import io.element.android.libraries.feed.api.core.FeedCommentValues
import io.element.android.libraries.feed.api.core.FeedCore
import io.element.android.libraries.feed.api.core.FeedCoreView
import io.element.android.libraries.feed.api.core.FeedCreateCommentAnswer
import io.element.android.libraries.feed.api.core.FeedCreatePostAnswer
import io.element.android.libraries.feed.api.core.FeedLikeOutcome
import io.element.android.libraries.feed.api.core.FeedListAnswer
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedListValues
import io.element.android.libraries.feed.api.core.FeedPostAnswer
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.core.FeedPostValues
import io.element.android.libraries.feed.api.core.FeedTicket
import io.element.android.libraries.feed.api.core.PendingFeedComment
import io.element.android.libraries.feed.api.core.PendingFeedPost
import io.element.android.libraries.platformsync.api.SyncLine
import org.matrix.rustcomponents.sdk.SpiralFeedCoreInterface
import org.matrix.rustcomponents.sdk.SpiralFeedListAnswer
import org.matrix.rustcomponents.sdk.SpiralFeedListAnswerer
import org.matrix.rustcomponents.sdk.SpiralFeedListValues
import org.matrix.rustcomponents.sdk.SpiralFeedListener
import org.matrix.rustcomponents.sdk.SpiralFeedViewValue
import timber.log.Timber

/**
 * The feed's core is the SDK's (R1): each call is one step of it, and the values cross as they are. Its tickets are `u64` there and
 * [FeedTicket] here, never mixed with the Agents tab's.
 */
internal class RustFeedCore(
    private val core: SpiralFeedCoreInterface,
) : FeedCore {
    override fun status(): SyncLine? = core.status()?.toLine()

    override fun watch(view: FeedCoreView, onChange: () -> Unit): AutoCloseable {
        val listener = object : SpiralFeedListener {
            override fun onUpdate(value: SpiralFeedViewValue) = onChange()
        }
        return core.subscribe(view.toSpiral(), listener).closing()
    }

    override fun post(id: String): FeedPostValues? = core.post(id)?.toValues()

    override fun comment(id: String): FeedCommentValues? = core.comment(id)?.toValues()

    override fun list(list: FeedListId): FeedListValues? = core.list(list.toSpiral())?.let { FeedListValues(it.ids, it.nextCursor) }

    override fun pendingPosts(): List<PendingFeedPost> = core.pendingPosts().map { PendingFeedPost(it.key, it.delivery.toDelivery()) }

    override fun pendingComments(): List<PendingFeedComment> =
        core.pendingComments().map { PendingFeedComment(it.key, it.post, it.delivery.toDelivery()) }

    override fun newPostCount(): Int = core.newPostsCount().toInt()

    override fun isStale(list: FeedListId): Boolean = core.list(list.toSpiral())?.isStale == true

    override fun upsert(posts: List<FeedPostValues>) = core.upsert(posts.map { it.toSpiral() })

    override fun upsertComments(comments: List<FeedCommentValues>) = core.upsertComments(comments.map { it.toSpiral() })

    override fun setList(list: FeedListId, values: FeedListValues, posts: List<FeedPostValues>) =
        core.setList(list.toSpiral(), values.toSpiral(), posts.map { it.toSpiral() })

    override fun addNewPosts(ids: List<String>) = core.addNewPosts(ids)

    override fun clearNewPosts() = core.clearNewPosts()

    override fun showList(list: FeedListId, owner: Long) = core.showList(list.toSpiral(), owner.toULong())

    override fun stopShowingList(list: FeedListId, owner: Long) = core.stopShowingList(list.toSpiral(), owner.toULong())

    override fun showPost(postId: String, owner: Long) = core.showPost(postId, owner.toULong())

    override fun stopShowingPost(postId: String, owner: Long) = core.stopShowingPost(postId, owner.toULong())

    override fun finishList(ticket: FeedTicket, answer: (held: FeedListValues?) -> FeedListAnswer) {
        // Runs inside the SDK's step: it must not throw, so a failure is a failed read.
        val answerer = object : SpiralFeedListAnswerer {
            override fun answer(held: SpiralFeedListValues?): SpiralFeedListAnswer = try {
                answer(held?.let { FeedListValues(it.ids, it.nextCursor) }).toSpiral()
            } catch (e: Exception) {
                Timber.tag("SpiralPlatform").e("A list's answer broke: ${e.javaClass.simpleName}")
                SpiralFeedListAnswer.Failed
            }
        }
        core.finishList(ticket.toSpiral(), answerer)
    }

    override fun finishPost(ticket: FeedTicket, answer: FeedPostAnswer) = core.finishPost(ticket.toSpiral(), answer.toSpiral())

    override fun finishBadge(ticket: FeedTicket, isRead: Boolean) = core.finishBadge(ticket.toSpiral(), isRead)

    override fun beginLike(postId: String): Boolean = core.beginLike(postId)

    override fun setLikes(postId: String, likes: FeedPostLikes) = core.setLikes(postId, likes.toSpiral())

    override fun endLike(postId: String, outcome: FeedLikeOutcome) = core.endLike(postId, outcome.toSpiral())

    override fun setHidden(postId: String, isHidden: Boolean) = core.setHidden(postId, isHidden)

    override fun removePost(postId: String) = core.removePost(postId)

    override fun publish(key: String) = core.publish(key)

    override fun retryPost(key: String): Boolean = core.retryPost(key)

    override fun discardPost(key: String): Boolean = core.discardPost(key)

    override fun revisePost(key: String, newKey: String): String = core.revisePost(key, newKey)

    override fun restorePost(original: String, from: String): Boolean = core.restorePost(original, from)

    override fun finishCreatePost(ticket: FeedTicket, answer: FeedCreatePostAnswer) = core.finishCreatePost(ticket.toSpiral(), answer.toSpiral())

    override fun sendComment(key: String, postId: String) = core.sendComment(key, postId)

    override fun retryComment(key: String): Boolean = core.retryComment(key)

    override fun discardComment(key: String): Boolean = core.discardComment(key)

    override fun finishCreateComment(ticket: FeedTicket, answer: FeedCreateCommentAnswer) =
        core.finishCreateComment(ticket.toSpiral(), answer.toSpiral())

    override fun removeComment(commentId: String, postId: String) = core.removeComment(commentId, postId)
}
