/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.feed.api.core.FeedPostCounts
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedAuthor
import io.element.android.libraries.feed.api.model.FeedContent
import io.element.android.libraries.feed.api.model.FeedContentKind
import io.element.android.libraries.feed.api.model.FeedPost
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The previews' now: their times never move. */
internal val PREVIEW_NOW: Instant = Instant.parse("2026-11-28T09:41:00Z")

internal fun aPreviewAuthor(
    userId: String = "@ann:spiral.md",
    name: String? = "Ann",
    isOfficial: Boolean = false,
    isNameWithheld: Boolean = false,
) = FeedAuthor(userId = userId, name = name, avatarUrl = null, bio = null, isOfficial = isOfficial, isNameWithheld = isNameWithheld)

internal fun aPreviewPost(
    id: String = "post-1",
    text: String = "First frost this morning. The tomatoes did not make it, but the kale is fine. Notes on https://example.org/garden",
    age: Duration = 5.minutes,
    author: FeedAuthor = aPreviewAuthor(),
    likes: Long = 0,
    comments: Long = 0,
    shares: Long = 0,
    isLiked: Boolean = false,
    isAuthor: Boolean = false,
    state: FeedPostState = FeedPostState.Visible,
    isSensitive: Boolean = false,
    kind: FeedContentKind = FeedContentKind.Text,
    commentsEnabled: Boolean = true,
) = FeedPost(
    id = id,
    createdAt = PREVIEW_NOW - age,
    author = author,
    content = FeedContent(kind = kind, text = text, media = persistentListOf(), isSensitive = isSensitive),
    counts = FeedPostCounts(likes = likes, comments = comments, shares = shares),
    isLiked = isLiked,
    isHidden = false,
    isAuthor = isAuthor,
    state = state,
    heldReason = null,
    commentsEnabled = commentsEnabled,
)

internal val PREVIEW_WELCOME = aPreviewPost(
    id = "welcome",
    text = "👋 Hi! This is the Spiral feed: the place where everyone on Spiral shares thoughts, news and the things that make them " +
        "smile. The newest is on top. Be kind, post your own photos, and report anything that breaks the rules.",
    age = 34.minutes,
    author = aPreviewAuthor(userId = "@spiral:spiral.md", name = "Spiral", isOfficial = true),
)

internal val PREVIEW_POSTS = listOf(
    aPreviewPost(id = "p1", likes = 12, comments = 3, shares = 1, isLiked = true),
    aPreviewPost(
        id = "p2",
        text = "Welcome to the Spiral feed. Be kind, post your own photos, and report anything that breaks the rules.",
        age = 1.days,
        author = aPreviewAuthor(userId = "@spiral:spiral.md", name = "Spiral", isOfficial = true),
    ),
    aPreviewPost(
        id = "p3",
        text = "Sunday pancakes are back. The secret is a spoon of yoghurt in the batter. Who wants the recipe?",
        age = 6.minutes,
        author = aPreviewAuthor(userId = "@iryna:spiral.md", name = "Iryna"),
        likes = 1234,
        comments = 5,
        shares = 2
    ),
    aPreviewPost(id = "p4", text = "", age = 30.minutes, author = aPreviewAuthor(userId = "@bob:spiral.md", name = "bob"), isSensitive = true),
)

/** One sample of the card. */
data class FeedPostCardSample(val post: FeedPost, val style: FeedPostCardStyle = FeedPostCardStyle.List, val isRevealed: Boolean = false)

class FeedPostCardSamplePreviewParam : PreviewParameterProvider<FeedPostCardSample> {
    override val values = sequenceOf(
        FeedPostCardSample(aPreviewPost(likes = 12, comments = 3, shares = 1, isLiked = true)),
        FeedPostCardSample(aPreviewPost(text = "Short and sweet.", age = 1.days, author = aPreviewAuthor(name = "Spiral", isOfficial = true))),
        FeedPostCardSample(PREVIEW_WELCOME, style = FeedPostCardStyle.Pinned),
        FeedPostCardSample(
            aPreviewPost(text = "Pinned and short.", author = aPreviewAuthor(name = "Spiral", isOfficial = true)),
            style = FeedPostCardStyle.Pinned
        ),
        FeedPostCardSample(aPreviewPost(isSensitive = true)),
        FeedPostCardSample(aPreviewPost(isSensitive = true, likes = 2), isRevealed = true),
        FeedPostCardSample(aPreviewPost(kind = FeedContentKind.Other("poll"))),
        FeedPostCardSample(aPreviewPost(author = aPreviewAuthor(name = null, isNameWithheld = true))),
        FeedPostCardSample(aPreviewPost(likes = 99_999, comments = 1, shares = 100, isAuthor = true, commentsEnabled = false)),
        FeedPostCardSample(aPreviewPost(state = FeedPostState.Gone)),
        FeedPostCardSample(aPreviewPost(text = "My first post, held for a moment.", isAuthor = true, state = FeedPostState.Held)),
        FeedPostCardSample(aPreviewPost(text = "Sensitive, and mine.", isAuthor = true, isSensitive = true), isRevealed = true),
        FeedPostCardSample(
            aPreviewPost(
                text = "Four links: https://spiral.md, https://example.org/a, http://example.com and www.wikipedia.org",
                author = aPreviewAuthor(name = "A name that is far too long to fit on one line of a phone's card"),
            )
        ),
    )
}
