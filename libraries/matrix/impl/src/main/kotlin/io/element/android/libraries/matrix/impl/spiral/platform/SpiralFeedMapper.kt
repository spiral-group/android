/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.platform

import io.element.android.libraries.feed.api.core.FeedBadge
import io.element.android.libraries.feed.api.core.FeedCommentValues
import io.element.android.libraries.feed.api.core.FeedCoreView
import io.element.android.libraries.feed.api.core.FeedCreateCommentAnswer
import io.element.android.libraries.feed.api.core.FeedCreatePostAnswer
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedEffect
import io.element.android.libraries.feed.api.core.FeedFailureCode
import io.element.android.libraries.feed.api.core.FeedLikeOutcome
import io.element.android.libraries.feed.api.core.FeedListAnswer
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedListValues
import io.element.android.libraries.feed.api.core.FeedPostAnswer
import io.element.android.libraries.feed.api.core.FeedPostCounts
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.core.FeedPostValues
import io.element.android.libraries.feed.api.core.FeedTicket
import io.element.android.libraries.platformsync.api.SyncLine
import org.matrix.rustcomponents.sdk.SpiralBadge
import org.matrix.rustcomponents.sdk.SpiralCommentValues
import org.matrix.rustcomponents.sdk.SpiralCounts
import org.matrix.rustcomponents.sdk.SpiralCreateCommentAnswer
import org.matrix.rustcomponents.sdk.SpiralCreatePostAnswer
import org.matrix.rustcomponents.sdk.SpiralDelivery
import org.matrix.rustcomponents.sdk.SpiralFeedEffect
import org.matrix.rustcomponents.sdk.SpiralFeedList
import org.matrix.rustcomponents.sdk.SpiralFeedListAnswer
import org.matrix.rustcomponents.sdk.SpiralFeedListValues
import org.matrix.rustcomponents.sdk.SpiralFeedView
import org.matrix.rustcomponents.sdk.SpiralLikeOutcome
import org.matrix.rustcomponents.sdk.SpiralLikes
import org.matrix.rustcomponents.sdk.SpiralPostAnswer
import org.matrix.rustcomponents.sdk.SpiralPostState
import org.matrix.rustcomponents.sdk.SpiralPostValues
import org.matrix.rustcomponents.sdk.SpiralSyncStatus

internal fun SpiralSyncStatus.toLine(): SyncLine = when (this) {
    SpiralSyncStatus.UPDATING -> SyncLine.Updating
    SpiralSyncStatus.NO_CONNECTION -> SyncLine.NoConnection
}

internal fun FeedTicket.toSpiral(): ULong = value.toULong()

internal fun FeedListId.toSpiral(): SpiralFeedList = when (this) {
    FeedListId.Latest -> SpiralFeedList.Latest
    FeedListId.OwnPosts -> SpiralFeedList.OwnPosts
    is FeedListId.Author -> SpiralFeedList.Author(userId)
    is FeedListId.Comments -> SpiralFeedList.Comments(postId)
    is FeedListId.Likers -> SpiralFeedList.Likers(postId)
    FeedListId.Activity -> SpiralFeedList.Activity
    FeedListId.Notices -> SpiralFeedList.Notices
}

internal fun SpiralFeedList.toListId(): FeedListId = when (this) {
    SpiralFeedList.Latest -> FeedListId.Latest
    SpiralFeedList.OwnPosts -> FeedListId.OwnPosts
    is SpiralFeedList.Author -> FeedListId.Author(author)
    is SpiralFeedList.Comments -> FeedListId.Comments(post)
    is SpiralFeedList.Likers -> FeedListId.Likers(post)
    SpiralFeedList.Activity -> FeedListId.Activity
    SpiralFeedList.Notices -> FeedListId.Notices
}

internal fun FeedCoreView.toSpiral(): SpiralFeedView = when (this) {
    is FeedCoreView.List -> SpiralFeedView.List(list.toSpiral())
    is FeedCoreView.Post -> SpiralFeedView.Post(id)
    FeedCoreView.Pending -> SpiralFeedView.Pending
    FeedCoreView.NewPosts -> SpiralFeedView.NewPosts
    FeedCoreView.Status -> SpiralFeedView.Status
}

/** A state newer than this build is [FeedPostState.Gone]: not shown, never a crash. */
internal fun SpiralPostState.toState(): FeedPostState = when (this) {
    SpiralPostState.Visible -> FeedPostState.Visible
    SpiralPostState.Held -> FeedPostState.Held
    SpiralPostState.HiddenAuthor -> FeedPostState.HiddenAuthor
    SpiralPostState.Removed -> FeedPostState.Removed
    SpiralPostState.Gone,
    is SpiralPostState.Other -> FeedPostState.Gone
}

internal fun FeedPostState.toSpiral(): SpiralPostState = when (this) {
    FeedPostState.Visible -> SpiralPostState.Visible
    FeedPostState.Held -> SpiralPostState.Held
    FeedPostState.HiddenAuthor -> SpiralPostState.HiddenAuthor
    FeedPostState.Removed -> SpiralPostState.Removed
    FeedPostState.Gone -> SpiralPostState.Gone
}

internal fun SpiralPostValues.toValues() = FeedPostValues(
    id = id,
    authorId = authorId,
    isAuthor = isAuthor,
    state = state.toState(),
    counts = FeedPostCounts(likes = counts.likes, comments = counts.comments, shares = counts.shares),
    isLiked = liked,
    isHidden = hidden,
)

internal fun FeedPostValues.toSpiral() = SpiralPostValues(
    id = id,
    authorId = authorId,
    isAuthor = isAuthor,
    state = state.toSpiral(),
    counts = SpiralCounts(likes = counts.likes, comments = counts.comments, shares = counts.shares),
    liked = isLiked,
    hidden = isHidden,
)

internal fun SpiralCommentValues.toValues() = FeedCommentValues(id = id, isVisible = isVisible, replyTo = replyTo)

internal fun FeedCommentValues.toSpiral() = SpiralCommentValues(id = id, isVisible = isVisible, replyTo = replyTo)

internal fun FeedListValues.toSpiral() = SpiralFeedListValues(ids = ids, nextCursor = nextCursor)

internal fun SpiralDelivery.toDelivery(): FeedDelivery = when (this) {
    SpiralDelivery.Sending -> FeedDelivery.Sending
    is SpiralDelivery.Failed -> FeedDelivery.Failed(FeedFailureCode(code))
}

internal fun FeedPostLikes.toSpiral() = SpiralLikes(likes = likes, liked = isLiked)

internal fun FeedLikeOutcome.toSpiral(): SpiralLikeOutcome = when (this) {
    is FeedLikeOutcome.Answered -> SpiralLikeOutcome.Answered(likes.toSpiral())
    is FeedLikeOutcome.Refused -> SpiralLikeOutcome.Refused(rollback.toSpiral())
}

internal fun FeedListAnswer.toSpiral(): SpiralFeedListAnswer = when (this) {
    is FeedListAnswer.Read -> SpiralFeedListAnswer.Read(
        list = list.toSpiral(),
        posts = posts.map { it.toSpiral() },
        comments = comments.map { it.toSpiral() },
        newPosts = newPosts,
    )
    FeedListAnswer.Kept -> SpiralFeedListAnswer.Kept
    FeedListAnswer.Failed -> SpiralFeedListAnswer.Failed
}

internal fun FeedPostAnswer.toSpiral(): SpiralPostAnswer = when (this) {
    is FeedPostAnswer.Read -> SpiralPostAnswer.Read(post.toSpiral())
    FeedPostAnswer.NotFound -> SpiralPostAnswer.NotFound
    FeedPostAnswer.Failed -> SpiralPostAnswer.Failed
}

internal fun FeedCreatePostAnswer.toSpiral(): SpiralCreatePostAnswer = when (this) {
    is FeedCreatePostAnswer.Made -> SpiralCreatePostAnswer.Made(post.toSpiral())
    is FeedCreatePostAnswer.KeyReused -> SpiralCreatePostAnswer.KeyReused(newKey)
    is FeedCreatePostAnswer.Failed -> SpiralCreatePostAnswer.Failed(code.name)
}

internal fun FeedCreateCommentAnswer.toSpiral(): SpiralCreateCommentAnswer = when (this) {
    is FeedCreateCommentAnswer.Made -> SpiralCreateCommentAnswer.Made(comment.toSpiral())
    is FeedCreateCommentAnswer.Failed -> SpiralCreateCommentAnswer.Failed(code.name)
}

internal fun SpiralBadge.toBadge(): FeedBadge = when (this) {
    SpiralBadge.ACTIVITY -> FeedBadge.Activity
    SpiralBadge.NOTICES -> FeedBadge.Notices
}

internal fun SpiralFeedEffect.toEffect(): FeedEffect = when (this) {
    is SpiralFeedEffect.ReadList -> FeedEffect.ReadList(list.toListId(), ticket.toFeedTicket())
    is SpiralFeedEffect.ReadPost -> FeedEffect.ReadPost(post, ticket.toFeedTicket())
    is SpiralFeedEffect.ReadBadge -> FeedEffect.ReadBadge(badge.toBadge(), ticket.toFeedTicket())
    is SpiralFeedEffect.CreatePost -> FeedEffect.CreatePost(key, ticket.toFeedTicket())
    is SpiralFeedEffect.CreateComment -> FeedEffect.CreateComment(key, post, ticket.toFeedTicket())
    is SpiralFeedEffect.SaveDraft -> FeedEffect.SaveDraft(key, previousKey)
    is SpiralFeedEffect.DeleteDraft -> FeedEffect.DeleteDraft(key)
}

private fun ULong.toFeedTicket() = FeedTicket(toLong())
