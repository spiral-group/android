/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.author

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.aPreviewPost
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Duration.Companion.minutes

/** W12 § 6.6's states. */
class FeedAuthorStatePreviewParam : PreviewParameterProvider<FeedAuthorState> {
    override val values: Sequence<FeedAuthorState>
        get() = sequenceOf(
            aFeedAuthorState(),
            aFeedAuthorState(content = FeedAuthorContent.Loading, posts = emptyList()),
            aFeedAuthorState(content = FeedAuthorContent.Posts(isEmpty = true), posts = emptyList()),
            aFeedAuthorState(content = FeedAuthorContent.NotAvailable, posts = emptyList()),
            aFeedAuthorState(content = FeedAuthorContent.Failed, posts = emptyList()),
            aFeedAuthorState(more = FeedMoreRow.Failed(FeedError.Transport)),
            aFeedAuthorState(header = PREVIEW_HEADER.copy(name = null, bio = null, isNameWithheld = true), canMessage = false),
            aFeedAuthorState(
                header = PREVIEW_HEADER.copy(userId = "@spiral:spiral.md", name = "Spiral", bio = "Spiral's own account.", isOfficial = true),
                canMessage = false,
                canBlock = false,
            ),
            aFeedAuthorState(isBlocked = true, canMessage = false, posts = emptyList()),
            aFeedAuthorState(
                isOwn = true,
                canMessage = false,
                canBlock = false,
                posts = listOf(
                    aPreviewPost(id = "o1", text = "Waiting for a moderator", age = 2.minutes, isAuthor = true, state = FeedPostState.Held),
                    aPreviewPost(id = "o2", text = "This one was removed", age = 20.minutes, isAuthor = true, state = FeedPostState.Removed),
                    aPreviewPost(id = "o3", isAuthor = true, likes = 3),
                ),
            ),
        )
}

private val PREVIEW_HEADER = FeedAuthorHeader(
    userId = "@ann:spiral.md",
    name = "Ann",
    avatarUrl = null,
    bio = "Gardener, hiker, bad at chess.",
    isOfficial = false,
    isNameWithheld = false,
)

internal fun aFeedAuthorState(
    header: FeedAuthorHeader? = PREVIEW_HEADER,
    isOwn: Boolean = false,
    content: FeedAuthorContent = FeedAuthorContent.Posts(isEmpty = false),
    posts: List<FeedPost> = listOf(aPreviewPost(id = "a1"), aPreviewPost(id = "a2", text = "Second post", age = 10.minutes, likes = 2)),
    more: FeedMoreRow = FeedMoreRow.Exhausted,
    canMessage: Boolean = true,
    canBlock: Boolean = true,
    isBlocked: Boolean = false,
) = FeedAuthorState(
    header = header,
    isOwn = isOwn,
    content = content,
    posts = posts.toImmutableList(),
    more = more,
    canMessage = canMessage,
    canBlock = canBlock,
    isBlocked = isBlocked,
    isOpeningChat = false,
    isBlocking = false,
    dialog = null,
    revealed = persistentSetOf(),
    pages = FeedPages.BUILT.copy(author = false),
    line = null,
    eventSink = {},
)
