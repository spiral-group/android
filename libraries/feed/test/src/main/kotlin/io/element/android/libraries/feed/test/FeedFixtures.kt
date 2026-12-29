/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

import io.element.android.libraries.feed.api.core.FeedPostCounts
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedActivityEntry
import io.element.android.libraries.feed.api.model.FeedActivityKind
import io.element.android.libraries.feed.api.model.FeedAuthor
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentReply
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.api.model.FeedContent
import io.element.android.libraries.feed.api.model.FeedContentKind
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticeStatement
import io.element.android.libraries.feed.api.model.FeedPage
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.model.FeedStanding
import io.element.android.libraries.feed.api.rules.FeedRules
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Instant

const val A_POST_ID = "01933f2a-0000-7000-8000-000000000001"
const val A_COMMENT_ID = "01933f2a-0000-7000-8000-0000000000c1"
const val A_FEED_USER_ID = "@ann:spiral.md"
val A_FEED_TIME: Instant = Instant.parse("2026-11-25T10:00:00Z")

fun aFeedAuthor(
    userId: String = A_FEED_USER_ID,
    name: String? = "Ann",
    isOfficial: Boolean = false,
    isNameWithheld: Boolean = false,
) = FeedAuthor(
    userId = userId,
    name = name,
    avatarUrl = null,
    bio = null,
    isOfficial = isOfficial,
    isNameWithheld = isNameWithheld,
)

fun aFeedPost(
    id: String = A_POST_ID,
    text: String = "Hello, Spiral",
    createdAt: Instant = A_FEED_TIME,
    author: FeedAuthor = aFeedAuthor(),
    likes: Long = 0,
    comments: Long = 0,
    isLiked: Boolean = false,
    isHidden: Boolean = false,
    isAuthor: Boolean = false,
    state: FeedPostState = FeedPostState.Visible,
    isSensitive: Boolean = false,
    kind: FeedContentKind = FeedContentKind.Text,
) = FeedPost(
    id = id,
    createdAt = createdAt,
    author = author,
    content = FeedContent(kind = kind, text = text, media = persistentListOf(), isSensitive = isSensitive),
    counts = FeedPostCounts(likes = likes, comments = comments, shares = 0),
    isLiked = isLiked,
    isHidden = isHidden,
    isAuthor = isAuthor,
    state = state,
    heldReason = null,
    commentsEnabled = true,
)

fun aFeedPage(vararg posts: FeedPost, nextCursor: String? = null, pinned: FeedPost? = null) =
    FeedPage(items = posts.toList().toImmutableList(), nextCursor = nextCursor, pinned = pinned)

fun aFeedComment(
    id: String = A_COMMENT_ID,
    postId: String = A_POST_ID,
    text: String = "So true",
    author: FeedAuthor = aFeedAuthor(userId = "@bob:spiral.md", name = "Bob"),
    replyTo: FeedCommentReply? = null,
    state: FeedCommentState = FeedCommentState.Visible,
    isSensitive: Boolean = false,
) = FeedComment(
    id = id,
    postId = postId,
    author = author,
    text = text,
    replyTo = replyTo,
    createdAt = A_FEED_TIME,
    state = state,
    heldReason = null,
    isAuthor = false,
    canDelete = false,
    isSensitive = isSensitive,
)

fun anActivityEntry(
    kind: FeedActivityKind = FeedActivityKind.Like,
    postId: String = A_POST_ID,
    commentId: String? = null,
    actors: List<FeedAuthor> = listOf(aFeedAuthor(userId = "@taras:spiral.md", name = "Taras")),
    total: Int = 1,
    preview: String? = null,
    isUnread: Boolean = true,
) = FeedActivityEntry(
    id = when (kind) {
        FeedActivityKind.Like -> "like:$postId:2026-11-25"
        FeedActivityKind.Comment -> "comment:${commentId ?: A_COMMENT_ID}"
        FeedActivityKind.Reply -> "reply:${commentId ?: A_COMMENT_ID}"
    },
    kind = kind,
    at = A_FEED_TIME,
    postId = postId,
    commentId = commentId,
    actors = actors.toImmutableList(),
    total = total,
    preview = preview,
    postPreview = "Hello, Spiral",
    isSensitive = false,
    isUnread = isUnread,
)

fun aNoticeStatement(isAutomated: Boolean = false) = FeedNoticeStatement(
    restriction = null,
    until = null,
    tier = null,
    trigger = null,
    isAutomated = isAutomated,
    isDetectedByAutomatedMeans = false,
    rule = null,
    ruleTitle = null,
    ruleExplanation = null,
    moderatorComment = null,
    legalGround = null,
    appealContact = null,
    targetKind = null,
    deadline = null,
    outcome = null,
)

fun aFeedNotice(
    id: String = "notice-1",
    kind: FeedNoticeKind = FeedNoticeKind.Held,
    postId: String? = A_POST_ID,
    commentId: String? = null,
    isRead: Boolean = false,
    statement: FeedNoticeStatement = aNoticeStatement(),
) = FeedNotice(
    id = id,
    kind = kind,
    createdAt = A_FEED_TIME,
    isRead = isRead,
    postId = postId,
    commentId = commentId,
    reportId = null,
    statement = statement,
)

fun aFeedStanding(
    rulesAccepted: Boolean = true,
    postsPerDay: Int? = 10,
    postsToday: Int = 0,
    rulesVersion: String = FeedRules.VERSION,
) = FeedStanding(
    rulesVersion = rulesVersion,
    rulesAccepted = rulesAccepted,
    postsPerDay = postsPerDay,
    postsToday = postsToday,
    suspendedUntil = null,
    commentsPerDay = null,
    commentsToday = null,
)
