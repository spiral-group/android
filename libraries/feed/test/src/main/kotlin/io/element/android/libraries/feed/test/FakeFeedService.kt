/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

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
import io.element.android.tests.testutils.lambda.lambdaError
import kotlin.time.Instant

/** One lambda per operation; an operation a test doesn't set fails it. */
class FakeFeedService(
    private val cachedFirstPageResult: () -> FeedPage? = { null },
    private val latestResult: suspend (String?, Boolean) -> FeedResult<FeedPage> = { _, _ -> lambdaError() },
    private val postResult: suspend (String, Boolean) -> FeedResult<FeedPost> = { _, _ -> lambdaError() },
    private val authorPostsResult: suspend (String, String?, Boolean) -> FeedResult<FeedPage> = { _, _, _ -> lambdaError() },
    private val ownPostsResult: suspend (String?, Boolean) -> FeedResult<FeedPage> = { _, _ -> lambdaError() },
    private val createPostResult: suspend (String, String) -> FeedResult<FeedPost> = { _, _ -> lambdaError() },
    private val deletePostResult: suspend (String) -> FeedResult<Unit> = { lambdaError() },
    private val setCommentsEnabledResult: suspend (String, Boolean) -> FeedResult<FeedPost> = { _, _ -> lambdaError() },
    private val standingResult: suspend () -> FeedResult<FeedStanding> = { lambdaError() },
    private val acceptRulesResult: suspend (String) -> FeedResult<FeedStanding> = { lambdaError() },
    private val setLikedResult: suspend (String, Boolean) -> FeedResult<FeedPostLikes> = { _, _ -> lambdaError() },
    private val setHiddenResult: suspend (String, Boolean) -> FeedResult<Unit> = { _, _ -> lambdaError() },
    private val likersResult: suspend (String, String?, Boolean) -> FeedResult<FeedLikersPage> = { _, _, _ -> lambdaError() },
    private val commentsResult: suspend (String, String?, Boolean) -> FeedResult<FeedCommentPage> = { _, _, _ -> lambdaError() },
    private val createCommentResult: suspend (String, String, String?, String) -> FeedResult<FeedComment> = { _, _, _, _ -> lambdaError() },
    private val deleteCommentResult: suspend (String) -> FeedResult<Unit> = { lambdaError() },
    private val shareResult: suspend (String, String, String?) -> FeedResult<FeedShareMessage> = { _, _, _ -> lambdaError() },
    private val reportResult: suspend (FeedReportTarget, FeedReportReason, String?) -> FeedResult<FeedReportReceipt> = { _, _, _ -> lambdaError() },
    private val noticesResult: suspend (String?, Int, Boolean) -> FeedResult<FeedNoticePage> = { _, _, _ -> lambdaError() },
    private val markNoticeReadResult: suspend (String) -> FeedResult<Unit> = { lambdaError() },
    private val activityResult: suspend (String?, Int, Boolean) -> FeedResult<FeedActivityPage> = { _, _, _ -> lambdaError() },
    private val markActivitySeenResult: suspend (Instant?) -> FeedResult<Int> = { lambdaError() },
    private val notificationSettingsResult: suspend () -> FeedResult<FeedNotificationSettings> = { lambdaError() },
    private val setNotificationSettingsResult: suspend (FeedNotificationSettings) -> FeedResult<FeedNotificationSettings> = { lambdaError() },
) : FeedService {
    override fun cachedFirstPage(): FeedPage? = cachedFirstPageResult()

    override suspend fun latest(cursor: String?, asked: Boolean) = latestResult(cursor, asked)

    override suspend fun post(id: String, asked: Boolean) = postResult(id, asked)

    override suspend fun authorPosts(userId: String, cursor: String?, asked: Boolean) = authorPostsResult(userId, cursor, asked)

    override suspend fun ownPosts(cursor: String?, asked: Boolean) = ownPostsResult(cursor, asked)

    override suspend fun createPost(text: String, idempotencyKey: String) = createPostResult(text, idempotencyKey)

    override suspend fun deletePost(id: String) = deletePostResult(id)

    override suspend fun setCommentsEnabled(postId: String, isEnabled: Boolean) = setCommentsEnabledResult(postId, isEnabled)

    override suspend fun standing() = standingResult()

    override suspend fun acceptRules(version: String) = acceptRulesResult(version)

    override suspend fun setLiked(postId: String, isLiked: Boolean) = setLikedResult(postId, isLiked)

    override suspend fun setHidden(postId: String, isHidden: Boolean) = setHiddenResult(postId, isHidden)

    override suspend fun likers(postId: String, cursor: String?, asked: Boolean) = likersResult(postId, cursor, asked)

    override suspend fun comments(postId: String, cursor: String?, asked: Boolean) = commentsResult(postId, cursor, asked)

    override suspend fun createComment(postId: String, text: String, replyTo: String?, idempotencyKey: String) =
        createCommentResult(postId, text, replyTo, idempotencyKey)

    override suspend fun deleteComment(id: String) = deleteCommentResult(id)

    override suspend fun share(postId: String, roomId: String, language: String?) = shareResult(postId, roomId, language)

    override suspend fun report(target: FeedReportTarget, reason: FeedReportReason, detail: String?) = reportResult(target, reason, detail)

    override suspend fun notices(cursor: String?, limit: Int, asked: Boolean) = noticesResult(cursor, limit, asked)

    override suspend fun markNoticeRead(id: String) = markNoticeReadResult(id)

    override suspend fun activity(cursor: String?, limit: Int, asked: Boolean) = activityResult(cursor, limit, asked)

    override suspend fun markActivitySeen(upTo: Instant?) = markActivitySeenResult(upTo)

    override suspend fun notificationSettings() = notificationSettingsResult()

    override suspend fun setNotificationSettings(settings: FeedNotificationSettings) = setNotificationSettingsResult(settings)
}
