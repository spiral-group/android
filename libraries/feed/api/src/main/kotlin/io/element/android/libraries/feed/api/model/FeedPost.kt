/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.model

import androidx.compose.runtime.Immutable
import io.element.android.libraries.feed.api.core.FeedPostCounts
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.core.FeedPostValues
import io.element.android.libraries.spiralrules.feed.FeedAuthorName
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Instant

/**
 * A post as the app owns it (W12 § 2). Its ids are lower-case. Every enumerated wire string is a type with an `Other`, so a newer value
 * degrades instead of failing a page; a state newer than this build is [FeedPostState.Gone], "not available".
 */
@Immutable
data class FeedPost(
    val id: String,
    val createdAt: Instant,
    val author: FeedAuthor,
    val content: FeedContent,
    val counts: FeedPostCounts,
    val isLiked: Boolean,
    val isHidden: Boolean,
    val isAuthor: Boolean,
    val state: FeedPostState,
    /** Only while [state] is [FeedPostState.Held]. */
    val heldReason: FeedHeldReason?,
    val commentsEnabled: Boolean,
) {
    /** What the store's merge rules see of it. */
    val values: FeedPostValues
        get() = FeedPostValues(
            id = id,
            authorId = author.userId,
            isAuthor = isAuthor,
            state = state,
            counts = counts,
            isLiked = isLiked,
            isHidden = isHidden,
        )

    /** The values the merge kept, over what was read. */
    fun with(values: FeedPostValues): FeedPost = copy(
        state = values.state,
        counts = values.counts,
        isLiked = values.isLiked,
        isHidden = values.isHidden,
        heldReason = heldReason.takeIf { values.state == FeedPostState.Held },
    )
}

@Immutable
data class FeedAuthor(
    val userId: String,
    /** `null` when unset, and always while [isNameWithheld]. */
    val name: String?,
    val avatarUrl: String?,
    /** One line of at most 160 characters; `null` while [isNameWithheld]. */
    val bio: String?,
    /** Spiral's own account: drawn with its seal. */
    val isOfficial: Boolean,
    /** The name breaks the rules: drawn as `screen_feed_author_withheld_name`, without the MXID or a bio. */
    val isNameWithheld: Boolean,
) {
    /** `null` for a withheld name, which the screens word themselves. */
    val displayName: String? get() = FeedAuthorName.of(userId, name, isNameWithheld)

    /** The MXID to show under the name: never while the name is withheld, as it carries the localpart. */
    val shownUserId: String? get() = userId.takeUnless { isNameWithheld }
}

@Immutable
data class FeedContent(
    val kind: FeedContentKind,
    /** Plain text, as written. */
    val text: String,
    val media: ImmutableList<FeedMediaRef>,
    /** Behind one "Show". */
    val isSensitive: Boolean,
)

@Immutable
sealed interface FeedContentKind {
    data object Text : FeedContentKind

    data object TextImages : FeedContentKind

    /** A kind newer than this build: "Update Spiral to see this post". */
    data class Other(val wireValue: String) : FeedContentKind

    companion object {
        fun from(wireValue: String): FeedContentKind = when (wireValue) {
            "text" -> Text
            "text_images" -> TextImages
            else -> Other(wireValue)
        }
    }
}

@Immutable
data class FeedMediaRef(
    val id: String,
    val mxcUrl: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val blurhash: String?,
    val altText: String?,
)

/** Why a post or a comment is held; seen by its author only. */
@Immutable
sealed interface FeedHeldReason {
    data object Filter : FeedHeldReason

    data object Reports : FeedHeldReason

    data object Moderator : FeedHeldReason

    data object Premoderation : FeedHeldReason

    data object Sla : FeedHeldReason

    data class Other(val wireValue: String) : FeedHeldReason

    companion object {
        fun from(wireValue: String): FeedHeldReason = when (wireValue) {
            "filter" -> Filter
            "reports" -> Reports
            "moderator" -> Moderator
            "premoderation" -> Premoderation
            "sla" -> Sla
            else -> Other(wireValue)
        }
    }
}

/** A page of posts. A page may be empty and still have a [nextCursor]: that is not the end. */
@Immutable
data class FeedPage(
    val items: ImmutableList<FeedPost>,
    /** Opaque; `null` at the end. */
    val nextCursor: String?,
    /** The pinned post above the first page of Latest; never in [items]. */
    val pinned: FeedPost?,
)
