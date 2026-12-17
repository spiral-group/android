/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.model

import androidx.compose.runtime.Immutable
import io.element.android.libraries.feed.api.core.FeedCommentValues
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Instant

/** A comment under a post (flat), oldest first in its list. */
@Immutable
data class FeedComment(
    /** UUIDv7, lower-case: sorting by it sorts by time. */
    val id: String,
    val postId: String,
    val author: FeedAuthor,
    val text: String,
    /** The comment it replies to, while the person may see it. */
    val replyTo: FeedCommentReply?,
    val createdAt: Instant,
    val state: FeedCommentState,
    /** Only while [state] is [FeedCommentState.Held]. */
    val heldReason: FeedHeldReason?,
    val isAuthor: Boolean,
    /** They wrote it, or it is under their post. */
    val canDelete: Boolean,
    /** Behind one "Show". */
    val isSensitive: Boolean,
) {
    val values: FeedCommentValues get() = FeedCommentValues(id, isVisible = state == FeedCommentState.Visible, replyTo = replyTo?.id)
}

@Immutable
data class FeedCommentReply(val id: String, val author: FeedAuthor)

@Immutable
sealed interface FeedCommentState {
    data object Visible : FeedCommentState

    /** Seen by its author only: "Under review". */
    data object Held : FeedCommentState

    /** Seen by its author only. */
    data object Removed : FeedCommentState

    /** A state newer than this build: "not available". */
    data class Other(val wireValue: String) : FeedCommentState

    companion object {
        fun from(wireValue: String): FeedCommentState = when (wireValue) {
            "visible" -> Visible
            "held" -> Held
            "removed" -> Removed
            else -> Other(wireValue)
        }
    }
}

/** Oldest first. */
@Immutable
data class FeedCommentPage(val items: ImmutableList<FeedComment>, val nextCursor: String?)

/** What the app sends into a chat to share a post, built by the server. */
@Immutable
data class FeedShareMessage(
    /** The post's text, a blank line and the line with the link, in the asked language. Sent as plain text. */
    val body: String,
    val shares: Int,
)

/** One person who liked a post. */
@Immutable
data class FeedLiker(val author: FeedAuthor, val likedAt: Instant)

/** Newest first. */
@Immutable
data class FeedLikersPage(val items: ImmutableList<FeedLiker>, val nextCursor: String?)
