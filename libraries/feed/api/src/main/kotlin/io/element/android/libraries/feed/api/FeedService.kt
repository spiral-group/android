/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api

import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.model.FeedActivityPage
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentPage
import io.element.android.libraries.feed.api.model.FeedLikersPage
import io.element.android.libraries.feed.api.model.FeedNoticePage
import io.element.android.libraries.feed.api.model.FeedNotificationSettings
import io.element.android.libraries.feed.api.model.FeedPage
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.feed.api.model.FeedReportReceipt
import io.element.android.libraries.feed.api.model.FeedReportTarget
import io.element.android.libraries.feed.api.model.FeedShareMessage
import io.element.android.libraries.feed.api.model.FeedStanding
import kotlin.time.Instant

/**
 * The feed's operations (W12 § 2), one per call, with the platform's types mapped to the app's. One per session.
 *
 * A read takes `asked`: whether the person asked for it (a pull, Retry, a tap on a failed row, the pill). One nobody asked for waits out
 * the read window once (`Retry-After`, 0–30 s, 5 s without) and reads again; one the person asked for answers [FeedError.RateLimited] at
 * once, so the screen says "slow down" and keeps what it shows. A write is sent once: a retry is the caller's, with the same key.
 */
interface FeedService {
    /** The last first page of Latest that was read, for the offline state; `null` when none was kept for this account here. */
    fun cachedFirstPage(): FeedPage?

    /**
     * Newest first. The first page (`cursor == null`) is kept for [cachedFirstPage]; it may carry the pinned post, and also waits out one
     * `TemporarilyUnavailable`.
     */
    suspend fun latest(cursor: String?, asked: Boolean): FeedResult<FeedPage>

    suspend fun post(id: String, asked: Boolean): FeedResult<FeedPost>

    /** One author's visible posts. */
    suspend fun authorPosts(userId: String, cursor: String?, asked: Boolean): FeedResult<FeedPage>

    /** The person's own posts in every state, so a held or removed one stays findable. */
    suspend fun ownPosts(cursor: String?, asked: Boolean): FeedResult<FeedPage>

    /** With the composer's key: a retry with the same key and text answers the post it already made. */
    suspend fun createPost(text: String, idempotencyKey: String): FeedResult<FeedPost>

    suspend fun deletePost(id: String): FeedResult<Unit>

    suspend fun setCommentsEnabled(postId: String, isEnabled: Boolean): FeedResult<FeedPost>

    suspend fun standing(): FeedResult<FeedStanding>

    /** [FeedError.RulesNotAccepted] or a conflict: the app's rules aren't the server's current ones. */
    suspend fun acceptRules(version: String): FeedResult<FeedStanding>

    /** The server's count after it. */
    suspend fun setLiked(postId: String, isLiked: Boolean): FeedResult<FeedPostLikes>

    suspend fun setHidden(postId: String, isHidden: Boolean): FeedResult<Unit>

    /** Newest first. */
    suspend fun likers(postId: String, cursor: String?, asked: Boolean): FeedResult<FeedLikersPage>

    /** Oldest first; the person's own in any state. */
    suspend fun comments(postId: String, cursor: String?, asked: Boolean): FeedResult<FeedCommentPage>

    /** One key per comment sent. */
    suspend fun createComment(postId: String, text: String, replyTo: String?, idempotencyKey: String): FeedResult<FeedComment>

    suspend fun deleteComment(id: String): FeedResult<Unit>

    /** The message the server built for [roomId], in [language] (`en`, `uk`, `ru`; English otherwise). */
    suspend fun share(postId: String, roomId: String, language: String?): FeedResult<FeedShareMessage>

    /** A second report of the same thing while the first is open answers that receipt, [FeedReportReceipt.isExisting]. */
    suspend fun report(target: FeedReportTarget, reason: FeedReportReason, detail: String?): FeedResult<FeedReportReceipt>

    /** Newest first. [limit]: 20 for the screen, 1 for the badge. */
    suspend fun notices(cursor: String?, limit: Int, asked: Boolean): FeedResult<FeedNoticePage>

    suspend fun markNoticeRead(id: String): FeedResult<Unit>

    /** Newest first, kinds this build knows only. [limit]: 20 for the screen, 1 for the badge, 50 for a push. */
    suspend fun activity(cursor: String?, limit: Int, asked: Boolean): FeedResult<FeedActivityPage>

    /** Up to [upTo], the newest entry shown (`null` is now): the unread count after it. */
    suspend fun markActivitySeen(upTo: Instant?): FeedResult<Int>

    suspend fun notificationSettings(): FeedResult<FeedNotificationSettings>

    /** All three kinds: the settings as the server stored them. */
    suspend fun setNotificationSettings(settings: FeedNotificationSettings): FeedResult<FeedNotificationSettings>
}

/** Page sizes (W12 § 5). */
object FeedPageSize {
    const val POSTS = 20
    const val COMMENTS = 20
    const val LIKERS = 30
    const val ACTIVITY = 20
    const val NOTICES = 20
    const val BADGE = 1
    const val PUSH_ACTIVITY = 50
}
