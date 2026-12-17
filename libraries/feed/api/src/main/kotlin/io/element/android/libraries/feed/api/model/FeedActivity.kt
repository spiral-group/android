/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Instant

/** What an activity entry is about. An entry of a kind newer than this build is left out of its page. */
enum class FeedActivityKind {
    /** The likes on one of the person's posts in one UTC day. */
    Like,

    /** A comment under one of the person's posts. */
    Comment,

    /** A reply to one of the person's comments. */
    Reply;

    companion object {
        fun from(wireValue: String): FeedActivityKind? = when (wireValue) {
            "like" -> Like
            "comment" -> Comment
            "reply" -> Reply
            else -> null
        }
    }
}

@Immutable
data class FeedActivityEntry(
    /** `like:<post>:<day>`, `comment:<id>`, `reply:<id>`: stable across pages and pushes. */
    val id: String,
    val kind: FeedActivityKind,
    val at: Instant,
    val postId: String,
    /** The comment of a comment or a reply: the post opens at it. */
    val commentId: String?,
    /** Newest first: up to three likers, or the comment's author. */
    val actors: ImmutableList<FeedAuthor>,
    /** Everyone in a like group; it may count people no longer shown. */
    val total: Int,
    /** The comment's text, one line. */
    val preview: String?,
    /** The post's text, one line. */
    val postPreview: String,
    val isSensitive: Boolean,
    val isUnread: Boolean,
) {
    /** "and N others". */
    val othersCount: Int get() = (total - 1).coerceAtLeast(0)
}

@Immutable
data class FeedActivityPage(
    /** Newest first, kinds this build knows only. */
    val items: ImmutableList<FeedActivityEntry>,
    val nextCursor: String?,
    /** At most 99: the badge. */
    val unread: Int,
    /** The newest entry the server sent, a kind this build leaves out included: the seen mark goes up to it. */
    val newestAt: Instant?,
)

/** Who an engagement push reaches. A string on the wire, so that `following` can come; a newer value is shown, not offered. */
@Immutable
sealed interface FeedPushAudience {
    val wireValue: String

    data object Everyone : FeedPushAudience {
        override val wireValue = "everyone"
    }

    data object Off : FeedPushAudience {
        override val wireValue = "off"
    }

    /** Sent back as it came. */
    data class Other(override val wireValue: String) : FeedPushAudience

    companion object {
        fun from(wireValue: String): FeedPushAudience = when (wireValue) {
            Everyone.wireValue -> Everyone
            Off.wireValue -> Off
            else -> Other(wireValue)
        }
    }
}

/** Notices always push. */
@Immutable
data class FeedNotificationSettings(
    val likes: FeedPushAudience,
    val comments: FeedPushAudience,
    val replies: FeedPushAudience,
)
