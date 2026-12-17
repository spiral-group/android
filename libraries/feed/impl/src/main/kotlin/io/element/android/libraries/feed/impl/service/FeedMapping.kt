/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.service

import io.element.android.libraries.feed.api.core.FeedPostCounts
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedActivityEntry
import io.element.android.libraries.feed.api.model.FeedActivityKind
import io.element.android.libraries.feed.api.model.FeedActivityPage
import io.element.android.libraries.feed.api.model.FeedAuthor
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentPage
import io.element.android.libraries.feed.api.model.FeedCommentReply
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.api.model.FeedContent
import io.element.android.libraries.feed.api.model.FeedContentKind
import io.element.android.libraries.feed.api.model.FeedHeldReason
import io.element.android.libraries.feed.api.model.FeedLiker
import io.element.android.libraries.feed.api.model.FeedLikersPage
import io.element.android.libraries.feed.api.model.FeedMediaRef
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticePage
import io.element.android.libraries.feed.api.model.FeedNoticeStatement
import io.element.android.libraries.feed.api.model.FeedNoticeTargetKind
import io.element.android.libraries.feed.api.model.FeedNoticeTrigger
import io.element.android.libraries.feed.api.model.FeedNotificationSettings
import io.element.android.libraries.feed.api.model.FeedPage
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.model.FeedPushAudience
import io.element.android.libraries.feed.api.model.FeedReportOutcome
import io.element.android.libraries.feed.api.model.FeedStanding
import kotlinx.collections.immutable.toImmutableList
import io.element.android.libraries.agentplatform.api.model.FeedActivityEntry as WireActivityEntry
import io.element.android.libraries.agentplatform.api.model.FeedActivityPage as WireActivityPage
import io.element.android.libraries.agentplatform.api.model.FeedAuthor as WireAuthor
import io.element.android.libraries.agentplatform.api.model.FeedComment as WireComment
import io.element.android.libraries.agentplatform.api.model.FeedCommentPage as WireCommentPage
import io.element.android.libraries.agentplatform.api.model.FeedLikersPage as WireLikersPage
import io.element.android.libraries.agentplatform.api.model.FeedNotice as WireNotice
import io.element.android.libraries.agentplatform.api.model.FeedNoticePage as WireNoticePage
import io.element.android.libraries.agentplatform.api.model.FeedNotificationSettings as WireNotificationSettings
import io.element.android.libraries.agentplatform.api.model.FeedPage as WirePage
import io.element.android.libraries.agentplatform.api.model.FeedPost as WirePost
import io.element.android.libraries.agentplatform.api.model.FeedStanding as WireStanding

/** The platform's types to the app's, at the one border (W12 § 2): ids lower-cased, wire strings to types that keep a newer value. */
internal object FeedMapping {
    fun page(wire: WirePage) = FeedPage(
        items = wire.items.map(::post).toImmutableList(),
        nextCursor = wire.nextCursor,
        pinned = wire.pinned?.let(::post),
    )

    fun post(wire: WirePost): FeedPost {
        val state = postState(wire.state)
        return FeedPost(
            id = wire.id.lowercase(),
            createdAt = wire.createdAt,
            author = author(wire.author),
            content = FeedContent(
                kind = FeedContentKind.from(wire.content.kind),
                text = wire.content.text,
                media = wire.content.media.map {
                    FeedMediaRef(it.id, it.mxc, it.mime, it.width, it.height, it.blurhash, it.alt)
                }.toImmutableList(),
                isSensitive = wire.content.sensitive,
            ),
            counts = FeedPostCounts(
                likes = wire.counts.likes.toLong(),
                comments = wire.counts.comments.toLong(),
                shares = wire.counts.shares.toLong(),
            ),
            isLiked = wire.viewer.liked,
            isHidden = wire.viewer.hidden,
            isAuthor = wire.viewer.isAuthor,
            state = state,
            heldReason = wire.heldReason?.takeIf { state == FeedPostState.Held }?.let(FeedHeldReason::from),
            commentsEnabled = wire.commentsEnabled,
        )
    }

    /** A state newer than this build is "not available", out of every list. */
    fun postState(wireValue: String): FeedPostState = when (wireValue) {
        "visible" -> FeedPostState.Visible
        "held" -> FeedPostState.Held
        "hidden_author" -> FeedPostState.HiddenAuthor
        "removed" -> FeedPostState.Removed
        else -> FeedPostState.Gone
    }

    /** A withheld name comes without one; a bio sent with it is left out all the same. */
    fun author(wire: WireAuthor): FeedAuthor {
        val isNameWithheld = wire.nameWithheld == true
        return FeedAuthor(
            userId = wire.mxid,
            name = wire.name.takeUnless { isNameWithheld },
            avatarUrl = wire.avatarMxc,
            bio = wire.bio.takeUnless { isNameWithheld },
            isOfficial = wire.official,
            isNameWithheld = isNameWithheld,
        )
    }

    fun commentPage(wire: WireCommentPage) = FeedCommentPage(wire.items.map(::comment).toImmutableList(), wire.nextCursor)

    fun comment(wire: WireComment): FeedComment {
        val state = FeedCommentState.from(wire.state)
        return FeedComment(
            id = wire.id.lowercase(),
            postId = wire.postId.lowercase(),
            author = author(wire.author),
            text = wire.text,
            replyTo = wire.replyTo?.let { FeedCommentReply(it.id.lowercase(), author(it.author)) },
            createdAt = wire.createdAt,
            state = state,
            heldReason = wire.heldReason?.takeIf { state == FeedCommentState.Held }?.let(FeedHeldReason::from),
            isAuthor = wire.viewer.isAuthor,
            canDelete = wire.viewer.canDelete,
            isSensitive = wire.sensitive == true,
        )
    }

    fun likersPage(wire: WireLikersPage) = FeedLikersPage(
        items = wire.items.map { FeedLiker(author(it.author), it.likedAt) }.toImmutableList(),
        nextCursor = wire.nextCursor,
    )

    /** An entry of a kind newer than this build is left out, but still moves the seen mark. */
    fun activityPage(wire: WireActivityPage) = FeedActivityPage(
        items = wire.items.mapNotNull(::activityEntry).toImmutableList(),
        nextCursor = wire.nextCursor,
        unread = wire.unread,
        newestAt = wire.items.maxOfOrNull { it.at },
    )

    private fun activityEntry(wire: WireActivityEntry): FeedActivityEntry? {
        val kind = FeedActivityKind.from(wire.kind) ?: return null
        return FeedActivityEntry(
            id = wire.id,
            kind = kind,
            at = wire.at,
            postId = wire.postId.lowercase(),
            commentId = wire.commentId?.lowercase(),
            actors = wire.actors.map(::author).toImmutableList(),
            total = wire.total,
            preview = wire.preview,
            postPreview = wire.postPreview,
            isSensitive = wire.sensitive,
            isUnread = wire.unread,
        )
    }

    fun noticePage(wire: WireNoticePage) = FeedNoticePage(wire.items.map(::notice).toImmutableList(), wire.nextCursor, wire.unread)

    private fun notice(wire: WireNotice): FeedNotice {
        val statement = wire.statement
        return FeedNotice(
            id = wire.id,
            kind = FeedNoticeKind.from(wire.kind),
            createdAt = wire.createdAt,
            isRead = wire.read,
            postId = wire.postId?.lowercase(),
            commentId = wire.commentId?.lowercase(),
            reportId = wire.reportId,
            statement = FeedNoticeStatement(
                restriction = statement.restriction?.let(FeedNoticeKind::from),
                until = statement.until,
                tier = statement.tier,
                trigger = statement.trigger?.let(FeedNoticeTrigger::from),
                isAutomated = statement.automated,
                isDetectedByAutomatedMeans = statement.detectedByAutomatedMeans == true,
                rule = statement.rule,
                ruleTitle = statement.ruleTitle,
                ruleExplanation = statement.ruleExplanation,
                moderatorComment = statement.moderatorComment,
                legalGround = statement.legalGround,
                appealContact = statement.appealContact,
                targetKind = statement.targetKind?.let(FeedNoticeTargetKind::from),
                deadline = statement.deadlineAt,
                outcome = statement.outcome?.let(FeedReportOutcome::from),
            ),
        )
    }

    fun standing(wire: WireStanding) = FeedStanding(
        rulesVersion = wire.rulesVersion,
        rulesAccepted = wire.rulesAccepted,
        postsPerDay = wire.postsPerDay,
        postsToday = wire.postsToday,
        suspendedUntil = wire.suspendedUntil,
        commentsPerDay = wire.commentsPerDay,
        commentsToday = wire.commentsToday,
    )

    fun notificationSettings(wire: WireNotificationSettings) = FeedNotificationSettings(
        likes = FeedPushAudience.from(wire.likes),
        comments = FeedPushAudience.from(wire.comments),
        replies = FeedPushAudience.from(wire.replies),
    )

    fun notificationSettings(settings: FeedNotificationSettings) = WireNotificationSettings(
        comments = settings.comments.wireValue,
        likes = settings.likes.wireValue,
        replies = settings.replies.wireValue,
    )
}
