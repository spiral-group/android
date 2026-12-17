/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.FeedPostRefusal
import io.element.android.features.feed.impl.composer.FeedRulesSheetState
import io.element.android.libraries.feed.api.PendingComment
import io.element.android.libraries.feed.api.model.FeedAuthor
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.api.rules.FeedNoticeContent
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedTextCounter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet

/** A post on its own page, with its comments (W12 § 6.3, § 6.5). */
@Immutable
data class FeedPostPageState(
    val content: FeedPostContent,
    /** Why the person's own post is held, removed or marked sensitive; only they see it. */
    val banner: FeedPostBanner?,
    /** The bar's "…"; empty hides it. */
    val menu: ImmutableList<FeedPostMenuItem>,
    /** `null` while the post isn't visible: a held or removed post has no comments. */
    val comments: FeedCommentsContent?,
    val commentItems: ImmutableList<FeedCommentItem>,
    /** The comments' bottom row: a button, never read by itself. */
    val more: FeedMoreRow,
    /** On a visible post with comments on. */
    val field: FeedCommentField?,
    /** Sensitive posts and comments the person showed on this page. */
    val revealed: ImmutableSet<String>,
    /** The comment to scroll to once its row is there; `null` once it was shown. */
    val focusedCommentId: String?,
    val progress: FeedPostProgress?,
    val dialog: FeedPostDialog?,
    /** The rules sheet, for a comment refused for them. */
    val rules: FeedRulesSheetState?,
    val pages: FeedPages,
    val line: SyncLine?,
    val eventSink: (FeedPostEvent) -> Unit,
)

@Immutable
sealed interface FeedPostContent {
    /** One placeholder of the card's size. */
    data object Loading : FeedPostContent

    data class Shown(val post: FeedPost) : FeedPostContent

    /** Gone, never there, or by someone the person blocks: no Retry. */
    data object NotAvailable : FeedPostContent

    /** The feed is off: Retry. */
    data object Unavailable : FeedPostContent

    /** The read failed and nothing shows: Retry. Never "not available" (W12 § 1, rule 1). */
    data object Failed : FeedPostContent
}

/** The author's banner above the card, by the post's state (W12 § 6.3). */
@Immutable
data class FeedPostBanner(val kind: Kind, val statement: FeedStatement) {
    enum class Kind(@StringRes val text: Int, val canDelete: Boolean) {
        Held(SpiralStrings.screen_feed_post_held_notice, canDelete = true),
        Removed(SpiralStrings.screen_feed_post_removed_notice, canDelete = true),
        Sensitive(SpiralStrings.screen_feed_post_sensitive_notice, canDelete = false),
    }
}

/** The moderation's statement under the banner: the newest notice of this kind about this post, among the latest 50. */
@Immutable
sealed interface FeedStatement {
    data object Loading : FeedStatement

    /** `null`: none among them; only the banner shows. */
    data class Found(val content: FeedNoticeContent?) : FeedStatement

    /** Retry. */
    data object Failed : FeedStatement
}

enum class FeedPostMenuItem {
    TurnCommentsOff,
    TurnCommentsOn,
    Hide,
    Report,
    Delete,
}

@Immutable
sealed interface FeedCommentsContent {
    /** Turned off, for someone else than the author: not read at all. */
    data object Off : FeedCommentsContent

    data object Loading : FeedCommentsContent

    /** The feed's 404 for the comments. */
    data object NotAvailable : FeedCommentsContent

    data object Failed : FeedCommentsContent

    /** [isOffForAuthor]: turned off, and the author still sees them. Empty only after a read that reached the end. */
    data class Shown(val isOffForAuthor: Boolean, val isEmpty: Boolean) : FeedCommentsContent
}

@Immutable
sealed interface FeedCommentItem {
    val key: String

    /**
     * [isNested]: a reply right under what it answers, set in, without "Replying to". [replyingTo]: the author it answers, when it isn't
     * right under it.
     */
    data class Comment(val comment: FeedComment, val isNested: Boolean, val replyingTo: FeedAuthor?, val canReply: Boolean) : FeedCommentItem {
        override val key: String get() = comment.id
    }

    data class Pending(val comment: PendingComment) : FeedCommentItem {
        override val key: String get() = comment.key
    }
}

@Immutable
data class FeedCommentField(
    val text: String,
    /** The comment answered, and its author's name as the header says it. */
    val replyTo: FeedComment?,
    /** From 900 code points. */
    val counter: FeedTextCounter?,
    /** 1…1,000 code points as the server counts them. */
    val canSend: Boolean,
    /** The standing says the day's comments are used up; Send stays: the server decides. */
    val dailyCap: Int?,
)

enum class FeedPostProgress {
    /** `screen_feed_post_deleting`, at once. */
    Deleting,

    /** A switch or an unhide that takes a moment: after 200 ms. */
    Working,
}

@Immutable
sealed interface FeedPostDialog {
    data object ConfirmDeletePost : FeedPostDialog

    data class ConfirmDeleteComment(val commentId: String) : FeedPostDialog

    /** A failure of an action of the page: the family's title and the message for what the server answered. */
    data class ActionFailed(@StringRes val title: Int, @StringRes val message: Int) : FeedPostDialog

    /** A comment refused, in the server's words. */
    data class CommentRefused(val refusal: FeedPostRefusal) : FeedPostDialog
}

sealed interface FeedPostEvent {
    data object Retry : FeedPostEvent

    data class Card(val action: FeedCardAction) : FeedPostEvent

    data class Menu(val item: FeedPostMenuItem) : FeedPostEvent

    data object Unhide : FeedPostEvent

    data object RetryStatement : FeedPostEvent

    data object DeletePost : FeedPostEvent

    data object ConfirmDeletePost : FeedPostEvent

    data object DismissDialog : FeedPostEvent

    data object LoadMoreComments : FeedPostEvent

    data object RetryComments : FeedPostEvent

    data class TextChanged(val text: String) : FeedPostEvent

    data object Send : FeedPostEvent

    data class ReplyTo(val commentId: String) : FeedPostEvent

    data object CancelReply : FeedPostEvent

    /** The focused comment was scrolled to. */
    data object FocusedCommentShown : FeedPostEvent

    data class RevealComment(val commentId: String) : FeedPostEvent

    data class DeleteComment(val commentId: String) : FeedPostEvent

    data class ConfirmDeleteComment(val commentId: String) : FeedPostEvent

    data class RetryComment(val key: String) : FeedPostEvent

    data class DiscardComment(val key: String) : FeedPostEvent

    data object AgreeToRules : FeedPostEvent

    data object DeclineRules : FeedPostEvent
}
