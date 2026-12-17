/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.PREVIEW_POSTS
import io.element.android.features.feed.impl.components.PREVIEW_WELCOME
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.PendingPost
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedFailureCode
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.spiralrules.feed.FeedCounts
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList

class FeedLatestStatePreviewParam : PreviewParameterProvider<FeedLatestState> {
    override val values = sequenceOf(
        aFeedLatestState(content = FeedLatestContent.Loading(showsPinned = true), posts = emptyList(), pinned = null),
        aFeedLatestState(content = FeedLatestContent.Loading(showsPinned = false), posts = emptyList(), pinned = null),
        aFeedLatestState(pill = FeedCounts.NewPosts.Count(3), bell = 3),
        aFeedLatestState(posts = emptyList(), pinned = null, more = FeedMoreRow.Exhausted),
        aFeedLatestState(content = FeedLatestContent.Posts(isOffline = true), pinned = null, line = SyncLine.NoConnection),
        aFeedLatestState(content = FeedLatestContent.Unavailable, posts = emptyList(), pinned = null),
        aFeedLatestState(content = FeedLatestContent.Failed, posts = emptyList(), pinned = null),
        aFeedLatestState(pill = FeedCounts.NewPosts.Many, bell = 120, line = SyncLine.Updating),
        aFeedLatestState(
            pinned = null,
            pending = listOf(
                PendingPost(
                    "k1",
                    "Morning walk by the river, the first frost of the year.",
                    FeedDelivery.Failed(FeedFailureCode("transport")),
                    FeedError.Transport
                ),
                PendingPost("k2", "And the kale is fine.", FeedDelivery.Sending, null),
            ),
            more = FeedMoreRow.Failed(FeedError.Transport),
        ),
        aFeedLatestState(isRefreshing = true, more = FeedMoreRow.Paused),
    )
}

internal fun aFeedLatestState(
    content: FeedLatestContent = FeedLatestContent.Posts(isOffline = false),
    pinned: FeedPost? = PREVIEW_WELCOME,
    posts: List<FeedPost> = PREVIEW_POSTS,
    pending: List<PendingPost> = emptyList(),
    more: FeedMoreRow = FeedMoreRow.Idle,
    pill: FeedCounts.NewPosts? = null,
    isRefreshing: Boolean = false,
    bell: Int? = null,
    line: SyncLine? = null,
    pages: FeedPages = FeedPages.NONE,
    isHiding: Boolean = false,
    eventSink: (FeedLatestEvent) -> Unit = {},
) = FeedLatestState(
    content = content,
    pinned = pinned,
    items = (pending.map { FeedLatestItem.Pending(it) } + posts.map { FeedLatestItem.Post(it, it.id) }).toImmutableList(),
    more = more,
    pill = pill,
    isRefreshing = isRefreshing,
    scrollToTopRequest = null,
    bell = bell,
    ownUser = MatrixUser(UserId("@mira:spiral.md"), displayName = "Mira"),
    line = line,
    revealed = persistentSetOf(),
    isHiding = isHiding,
    pages = pages,
    eventSink = eventSink,
)
