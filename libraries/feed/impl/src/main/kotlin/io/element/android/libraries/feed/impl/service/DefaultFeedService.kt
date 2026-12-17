/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.service

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformProblemType
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AcceptFeedRulesRequest
import io.element.android.libraries.agentplatform.api.model.CreateFeedCommentRequest
import io.element.android.libraries.agentplatform.api.model.CreateFeedPostContent
import io.element.android.libraries.agentplatform.api.model.CreateFeedPostRequest
import io.element.android.libraries.agentplatform.api.model.FeedActivitySeenRequest
import io.element.android.libraries.agentplatform.api.model.FeedReportRequest
import io.element.android.libraries.agentplatform.api.model.ShareFeedPostRequest
import io.element.android.libraries.agentplatform.api.model.UpdateFeedPostRequest
import io.element.android.libraries.agentplatform.api.retryDelay
import io.element.android.libraries.agentplatform.api.retryOnceWhenRateLimited
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.FeedAnswerStore
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPageSize
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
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
import io.element.android.libraries.feed.impl.cache.FeedPageCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Instant

/**
 * [FeedService] over A8's client. A `401` was already replayed once by the client, 700 ms later with the newest token; what comes here
 * is final. Nothing is retried by itself but a read nobody asked for, once, over the read window.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultFeedService(
    private val client: AgentPlatformClient,
    private val pageCache: FeedPageCache,
    private val answers: FeedAnswerStore,
    private val dispatchers: CoroutineDispatchers,
) : FeedService {
    private val feed get() = client.feed

    override fun cachedFirstPage(): FeedPage? = pageCache.read()

    override suspend fun latest(cursor: String?, asked: Boolean): FeedResult<FeedPage> {
        val result = read(asked, retriesWhenUnavailable = cursor == null) { feed.getLatest(cursor, FeedPageSize.POSTS) }
        // Every first page that was read, and only that, is kept for an offline start.
        if (cursor == null && result is AgentPlatformResult.Success) withContext(dispatchers.io) { pageCache.write(result.value) }
        return result.answer(FeedRoute.Page, cursor) { FeedMapping.page(it.value) }.also { answer ->
            // The Feed tab's first page is the feed's answer too, so the notification settings know it before they are opened (iOS 1.0.4)
            if (cursor == null) {
                when {
                    answer is FeedResult.Success -> answers.keep(isOn = true)
                    (answer as? FeedResult.Failure)?.error == FeedError.Unavailable -> answers.keep(isOn = false)
                }
            }
        }
    }

    override suspend fun post(id: String, asked: Boolean): FeedResult<FeedPost> =
        read(asked) { feed.getPost(id) }.answer(FeedRoute.Post) { FeedMapping.post(it.value) }

    override suspend fun authorPosts(userId: String, cursor: String?, asked: Boolean): FeedResult<FeedPage> =
        read(asked) { feed.listAuthorPosts(userId, cursor, FeedPageSize.POSTS) }
            .answer(FeedRoute.Lookup, cursor) { FeedMapping.page(it.value) }

    override suspend fun ownPosts(cursor: String?, asked: Boolean): FeedResult<FeedPage> =
        read(asked) { feed.listOwnPosts(state = null, cursor = cursor, limit = FeedPageSize.POSTS) }
            .answer(FeedRoute.Page, cursor) { FeedMapping.page(it.value) }

    override suspend fun createPost(text: String, idempotencyKey: String): FeedResult<FeedPost> =
        feed.createPost(
            // The empty list goes too: without it the field would be left out.
            CreateFeedPostRequest(CreateFeedPostContent(kind = "text", text = text, mediaIds = emptyList()), idempotencyKey)
        ).answer(FeedRoute.Body) { FeedMapping.post(it.value) }

    override suspend fun deletePost(id: String): FeedResult<Unit> =
        feed.deletePost(id).answer(FeedRoute.Other) { }

    override suspend fun setCommentsEnabled(postId: String, isEnabled: Boolean): FeedResult<FeedPost> =
        feed.patchPost(postId, UpdateFeedPostRequest(commentsEnabled = isEnabled)).answer(FeedRoute.Other) { FeedMapping.post(it.value) }

    override suspend fun standing(): FeedResult<FeedStanding> =
        feed.getStanding().answer(FeedRoute.Other) { FeedMapping.standing(it.value) }

    override suspend fun acceptRules(version: String): FeedResult<FeedStanding> =
        feed.acceptRules(AcceptFeedRulesRequest(version)).answer(FeedRoute.Other) { FeedMapping.standing(it.value) }

    override suspend fun setLiked(postId: String, isLiked: Boolean): FeedResult<FeedPostLikes> =
        (if (isLiked) feed.putLike(postId) else feed.deleteLike(postId))
            .answer(FeedRoute.Other) { FeedPostLikes(it.value.likes.toLong(), it.value.liked) }

    override suspend fun setHidden(postId: String, isHidden: Boolean): FeedResult<Unit> =
        (if (isHidden) feed.putHide(postId) else feed.deleteHide(postId)).answer(FeedRoute.Other) { }

    override suspend fun likers(postId: String, cursor: String?, asked: Boolean): FeedResult<FeedLikersPage> =
        read(asked) { feed.getLikes(postId, cursor, FeedPageSize.LIKERS) }
            .answer(FeedRoute.Lookup, cursor) { FeedMapping.likersPage(it.value) }

    override suspend fun comments(postId: String, cursor: String?, asked: Boolean): FeedResult<FeedCommentPage> =
        read(asked) { feed.getComments(postId, cursor, FeedPageSize.COMMENTS) }
            .answer(FeedRoute.Page, cursor) { FeedMapping.commentPage(it.value) }

    override suspend fun createComment(postId: String, text: String, replyTo: String?, idempotencyKey: String): FeedResult<FeedComment> =
        feed.postComment(postId, CreateFeedCommentRequest(idempotencyKey = idempotencyKey, text = text, replyTo = replyTo))
            .answer(FeedRoute.Body) { FeedMapping.comment(it.value) }

    override suspend fun deleteComment(id: String): FeedResult<Unit> =
        feed.deleteComment(id).answer(FeedRoute.Other) { }

    override suspend fun share(postId: String, roomId: String, language: String?): FeedResult<FeedShareMessage> =
        feed.postShare(postId, ShareFeedPostRequest(roomId = roomId, lang = language))
            .answer(FeedRoute.Other) { FeedShareMessage(it.value.content.body, it.value.shares) }

    override suspend fun report(target: FeedReportTarget, reason: FeedReportReason, detail: String?): FeedResult<FeedReportReceipt> {
        val request = FeedReportRequest(reason = reason.wireValue, detail = detail)
        val result = when (target) {
            is FeedReportTarget.Post -> feed.reportPost(target.id, request)
            is FeedReportTarget.Comment -> feed.reportComment(target.id, request)
            is FeedReportTarget.Author -> feed.reportAuthor(target.userId, request)
        }
        // 201 is a new report; 200 the receipt of the one still open.
        return result.answer(FeedRoute.Body) { FeedReportReceipt(it.value.reportId, it.value.deadlineAt, isExisting = it.status == 200) }
    }

    override suspend fun notices(cursor: String?, limit: Int, asked: Boolean): FeedResult<FeedNoticePage> =
        read(asked) { feed.getNotices(cursor, limit) }.answer(FeedRoute.Page, cursor) { FeedMapping.noticePage(it.value) }

    override suspend fun markNoticeRead(id: String): FeedResult<Unit> =
        feed.postNoticeRead(id).answer(FeedRoute.Other) { }

    override suspend fun activity(cursor: String?, limit: Int, asked: Boolean): FeedResult<FeedActivityPage> =
        read(asked) { feed.getActivity(cursor, limit) }.answer(FeedRoute.Page, cursor) { FeedMapping.activityPage(it.value) }

    override suspend fun markActivitySeen(upTo: Instant?): FeedResult<Int> =
        feed.postActivitySeen(FeedActivitySeenRequest(at = upTo)).answer(FeedRoute.Other) { it.value.unread }

    override suspend fun notificationSettings(): FeedResult<FeedNotificationSettings> =
        feed.getNotificationSettings().answer(FeedRoute.Other) { FeedMapping.notificationSettings(it.value) }

    override suspend fun setNotificationSettings(settings: FeedNotificationSettings): FeedResult<FeedNotificationSettings> =
        feed.putNotificationSettings(FeedMapping.notificationSettings(settings))
            .answer(FeedRoute.Other) { FeedMapping.notificationSettings(it.value) }

    private inline fun <T, R> AgentPlatformResult<T>.answer(
        route: FeedRoute,
        cursor: String? = null,
        transform: (AgentPlatformResult.Success<T>) -> R,
    ): FeedResult<R> = toFeedResult(route, cursor, transform)

    /**
     * W12 § 2.2: a read nobody asked for waits out the read window once; one the person asked for answers at once. The first page of
     * Latest also waits out one `TemporarilyUnavailable`, asked or not.
     */
    private suspend fun <T> read(
        asked: Boolean,
        retriesWhenUnavailable: Boolean = false,
        call: suspend () -> AgentPlatformResult<T>,
    ): AgentPlatformResult<T> {
        val first = if (asked) call() else retryOnceWhenRateLimited(call)
        val error = first.errorOrNull() as? AgentPlatformError.Http
        if (!retriesWhenUnavailable || error?.problemType != AgentPlatformProblemType.FeedTemporarilyUnavailable) return first
        delay(error.retryDelay())
        return call()
    }
}
