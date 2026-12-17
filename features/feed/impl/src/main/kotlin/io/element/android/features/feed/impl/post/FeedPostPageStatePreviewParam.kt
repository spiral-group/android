/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.FeedPostRefusal
import io.element.android.features.feed.impl.components.FeedWords
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.aPreviewAuthor
import io.element.android.features.feed.impl.components.aPreviewPost
import io.element.android.libraries.feed.api.PendingComment
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedFailureCode
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentReply
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticeStatement
import io.element.android.libraries.feed.api.model.FeedNoticeTrigger
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.api.rules.FeedNoticeContent
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Duration.Companion.minutes

/** W12 § 6.3's states, as A19-A21 § 9 lists them for `FeedPostView`. */
class FeedPostPageStatePreviewParam : PreviewParameterProvider<FeedPostPageState> {
    override val values: Sequence<FeedPostPageState>
        get() = sequenceOf(
            aFeedPostPageState(content = FeedPostContent.Loading, comments = null, items = persistentListOf(), field = null, menu = persistentListOf()),
            aFeedPostPageState(),
            aFeedPostPageState(comments = FeedCommentsContent.Shown(isOffForAuthor = false, isEmpty = true), items = persistentListOf()),
            aFeedPostPageState(comments = FeedCommentsContent.Loading, items = persistentListOf()),
            aFeedPostPageState(comments = FeedCommentsContent.Failed, items = persistentListOf()),
            aFeedPostPageState(more = FeedMoreRow.Idle),
            aFeedPostPageState(
                content = FeedPostContent.Shown(aPreviewPost(likes = 12, comments = 3, shares = 1, commentsEnabled = false)),
                comments = FeedCommentsContent.Off,
                items = persistentListOf(),
                field = null,
            ),
            aFeedPostPageState(
                content = FeedPostContent.Shown(aPreviewPost(likes = 12, comments = 3, isAuthor = true, commentsEnabled = false)),
                comments = FeedCommentsContent.Shown(isOffForAuthor = true, isEmpty = false),
                field = null,
                menu = persistentListOf(FeedPostMenuItem.TurnCommentsOn, FeedPostMenuItem.Delete),
            ),
            aFeedPostPageState(
                content = FeedPostContent.Shown(aPreviewPost(text = "Waiting for a moderator", age = 2.minutes, isAuthor = true, state = FeedPostState.Held)),
                banner = FeedPostBanner(FeedPostBanner.Kind.Held, FeedStatement.Found(FeedNoticeContent.of(PREVIEW_NOTICE))),
                comments = null,
                items = persistentListOf(),
                field = null,
                menu = persistentListOf(FeedPostMenuItem.Delete),
            ),
            aFeedPostPageState(
                content = FeedPostContent.Shown(aPreviewPost(text = "Waiting for a moderator", isAuthor = true, state = FeedPostState.Removed)),
                banner = FeedPostBanner(FeedPostBanner.Kind.Removed, FeedStatement.Failed),
                comments = null,
                items = persistentListOf(),
                field = null,
                menu = persistentListOf(FeedPostMenuItem.Delete),
            ),
            aFeedPostPageState(
                content = FeedPostContent.Shown(aPreviewPost(isAuthor = true, isSensitive = true)),
                banner = FeedPostBanner(FeedPostBanner.Kind.Sensitive, FeedStatement.Found(null)),
            ),
            aFeedPostPageState(content = FeedPostContent.Shown(aPreviewPost(likes = 12).copy(isHidden = true)), menu = persistentListOf()),
            aFeedPostPageState(field = PREVIEW_FIELD.copy(text = "Same for me", replyTo = PREVIEW_COMMENTS.first(), canSend = true)),
            aFeedPostPageState(
                dialog = FeedPostDialog.ActionFailed(SpiralStrings.screen_feed_post_delete_failed, SpiralStrings.screen_feed_post_delete_failed_message)
            ),
            aFeedPostPageState(
                dialog = FeedPostDialog.CommentRefused(
                    FeedPostRefusal(
                        SpiralStrings.screen_feed_composer_error_link_refused_title,
                        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_link_refused_message)
                    )
                )
            ),
            aFeedPostPageState(content = FeedPostContent.NotAvailable, comments = null, items = persistentListOf(), field = null, menu = persistentListOf()),
            aFeedPostPageState(content = FeedPostContent.Unavailable, comments = null, items = persistentListOf(), field = null, menu = persistentListOf()),
            aFeedPostPageState(content = FeedPostContent.Failed, comments = null, items = persistentListOf(), field = null, menu = persistentListOf()),
        )
}

private val PREVIEW_COMMENTS = listOf(
    aPreviewComment(id = "c1", text = "Same here, the kale always survives.", author = aPreviewAuthor(userId = "@bob:spiral.md", name = "bob"), age = 4),
    aPreviewComment(
        id = "c2",
        text = "It does! Notes at https://example.org/kale",
        age = 3,
        replyTo = FeedCommentReply("c1", aPreviewAuthor(userId = "@bob:spiral.md", name = "bob")),
        isAuthor = true,
    ),
    aPreviewComment(
        id = "c3",
        text = "A sensitive one",
        author = aPreviewAuthor(userId = "@spiral:spiral.md", name = "Spiral", isOfficial = true),
        age = 2,
        isSensitive = true,
    ),
    aPreviewComment(id = "c4", text = "Waiting for a moderator", age = 1, state = FeedCommentState.Held, isAuthor = true),
)

private val PREVIEW_FIELD = FeedCommentField(text = "", replyTo = null, counter = null, canSend = false, dailyCap = null)

private val PREVIEW_NOTICE = FeedNotice(
    id = "n1",
    kind = FeedNoticeKind.Held,
    createdAt = PREVIEW_NOW,
    isRead = false,
    postId = "post-1",
    commentId = null,
    reportId = null,
    statement = FeedNoticeStatement(
        restriction = null,
        until = null,
        tier = null,
        trigger = FeedNoticeTrigger.Filter,
        isAutomated = true,
        isDetectedByAutomatedMeans = true,
        rule = null,
        ruleTitle = "Be kind",
        ruleExplanation = null,
        moderatorComment = null,
        legalGround = null,
        appealContact = "appeals@spiral.md",
        targetKind = null,
        deadline = null,
        outcome = null,
    ),
)

private fun aPreviewComment(
    id: String,
    text: String,
    age: Int,
    author: io.element.android.libraries.feed.api.model.FeedAuthor = aPreviewAuthor(),
    replyTo: FeedCommentReply? = null,
    state: FeedCommentState = FeedCommentState.Visible,
    isAuthor: Boolean = false,
    isSensitive: Boolean = false,
) = FeedComment(
    id = id,
    postId = "post-1",
    author = author,
    text = text,
    replyTo = replyTo,
    createdAt = PREVIEW_NOW - age.minutes,
    state = state,
    heldReason = null,
    isAuthor = isAuthor,
    canDelete = isAuthor,
    isSensitive = isSensitive,
)

internal fun aFeedPostPageState(
    content: FeedPostContent = FeedPostContent.Shown(aPreviewPost(likes = 12, comments = 3, shares = 1, isLiked = true)),
    banner: FeedPostBanner? = null,
    menu: ImmutableList<FeedPostMenuItem> = persistentListOf(FeedPostMenuItem.Hide),
    comments: FeedCommentsContent? = FeedCommentsContent.Shown(isOffForAuthor = false, isEmpty = false),
    items: ImmutableList<FeedCommentItem> = (
        commentItems(PREVIEW_COMMENTS, hasField = true) +
            FeedCommentItem.Pending(PendingComment("k1", "post-1", "On its way", null, FeedDelivery.Failed(FeedFailureCode("transport")), null))
        ).toImmutableList(),
    more: FeedMoreRow = FeedMoreRow.Exhausted,
    field: FeedCommentField? = PREVIEW_FIELD,
    dialog: FeedPostDialog? = null,
    focusedCommentId: String? = null,
) = FeedPostPageState(
    content = content,
    banner = banner,
    menu = menu,
    comments = comments,
    commentItems = items,
    more = more,
    field = field,
    revealed = persistentSetOf(),
    focusedCommentId = focusedCommentId,
    progress = null,
    dialog = dialog,
    rules = null,
    pages = FeedPages.BUILT,
    line = null,
    eventSink = {},
)
