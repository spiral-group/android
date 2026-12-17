/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import androidx.compose.runtime.Immutable
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.libraries.feed.api.PendingPost
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.spiralrules.feed.FeedCounts
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet

/** Latest, the Feed tab's root (W12 § 6.1, A19-A21 § 7.4). */
@Immutable
data class FeedLatestState(
    val content: FeedLatestContent,
    /** Shown once on top, in its own card, over a list or the offline page. */
    val pinned: FeedPost?,
    /** The person's posts on their way or refused, then the posts; each with a key that stays when a sent one becomes a post. */
    val items: ImmutableList<FeedLatestItem>,
    val more: FeedMoreRow,
    /** «N new posts» over the list; `null` for none. */
    val pill: FeedCounts.NewPosts?,
    val isRefreshing: Boolean,
    /** A request to show the list's top not yet carried out: after the person's own post, after the pill. */
    val scrollToTopRequest: Long?,
    /** Unread activity and notices; `null` before either was counted. */
    val bell: Int?,
    val ownUser: MatrixUser,
    val line: SyncLine?,
    /** Sensitive posts the person showed on this screen. */
    val revealed: ImmutableSet<String>,
    /** A hide waits for the server: progress over the screen once it takes a moment. */
    val isHiding: Boolean,
    /** The pages this build has: a control for one it hasn't isn't a button. */
    val pages: FeedPages,
    val eventSink: (FeedLatestEvent) -> Unit,
) {
    /** The end of the list was read and there is nothing at all. Never after a failed read (W12 § 1, rule 1). */
    val isEmpty: Boolean
        get() = content is FeedLatestContent.Posts && !content.isOffline && pinned == null && items.isEmpty() && more == FeedMoreRow.Exhausted
}

@Immutable
sealed interface FeedLatestContent {
    /** Placeholders of the final size; the first as the pinned card when one is expected. */
    data class Loading(val showsPinned: Boolean) : FeedLatestContent

    /** The list, or with [isOffline] the page kept on the device under a banner with Retry, and no paging. */
    data class Posts(val isOffline: Boolean) : FeedLatestContent

    /** The feed is off. */
    data object Unavailable : FeedLatestContent

    /** Nothing to show, and nothing kept. */
    data object Failed : FeedLatestContent
}

@Immutable
sealed interface FeedLatestItem {
    /** Stable for the session: a pending post's key, which its post keeps once it is made. */
    val key: String

    data class Pending(val post: PendingPost) : FeedLatestItem {
        override val key: String get() = post.key
    }

    data class Post(val post: FeedPost, override val key: String) : FeedLatestItem
}

sealed interface FeedLatestEvent {
    data object PullToRefresh : FeedLatestEvent

    /** The bottom row came into view ([asked] false) or was tapped. */
    data class LoadMore(val asked: Boolean) : FeedLatestEvent

    /** Retry on a failed first page, or on the offline banner. */
    data object Retry : FeedLatestEvent

    data object TapPill : FeedLatestEvent

    data class Card(val postId: String, val action: FeedCardAction) : FeedLatestEvent

    /** The list went to its top for [request]. */
    data class ScrolledToTop(val request: Long) : FeedLatestEvent

    data class RetryPost(val key: String) : FeedLatestEvent

    data class DiscardPost(val key: String) : FeedLatestEvent
}
