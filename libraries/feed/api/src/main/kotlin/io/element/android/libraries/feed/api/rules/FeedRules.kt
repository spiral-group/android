/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.rules

import io.element.android.libraries.feed.api.model.FeedActivityKind

/** The feed rules built into this app: the rules sheet's text. It must equal the server's `FEED_RULES_VERSION`. */
object FeedRules {
    const val VERSION = "2026-10-27"

    /**
     * The server's rules are newer than the ones this app shows: accepting ours would be refused, so the person is asked to update.
     * Versions are ISO dates, so they compare as strings.
     */
    fun isOutdated(serverVersion: String?): Boolean = serverVersion != null && VERSION < serverVersion
}

/** The entry of `GET /feed/activity` that an engagement push names (W12 § 8); `null` for a push that names none. */
object FeedPushEntryId {
    fun of(kind: String, id: String, group: String?): String? = when (kind) {
        "feed_like" -> group?.let { "like:$id:$it" }
        "feed_comment" -> "comment:$id"
        "feed_reply" -> "reply:$id"
        else -> null
    }
}

/** What an activity row says, in words the screens and an engagement push both take: "Taras and 3 others liked your post", "Taras: so true". */
data class FeedActivityWords(val title: Title, val context: Context?) {
    sealed interface Title {
        data class LikedOne(val name: String) : Title

        /** [others] is the count for "N others". */
        data class LikedMany(val name: String, val others: Int) : Title

        data class Quote(val name: String, val text: String) : Title

        /** A comment whose text didn't come: the name alone. */
        data class Name(val name: String) : Title
    }

    /** The line under a comment's or a reply's words. */
    enum class Context {
        Comment,
        Reply,
    }

    companion object {
        /** [name] is the newest actor's, as the lists show it (a withheld one already worded). */
        fun of(kind: FeedActivityKind, name: String, total: Int, preview: String?): FeedActivityWords = when (kind) {
            FeedActivityKind.Like -> {
                val others = (total - 1).coerceAtLeast(0)
                FeedActivityWords(if (others > 0) Title.LikedMany(name, others) else Title.LikedOne(name), context = null)
            }
            FeedActivityKind.Comment,
            FeedActivityKind.Reply -> FeedActivityWords(
                title = preview?.let { Title.Quote(name, it) } ?: Title.Name(name),
                context = if (kind == FeedActivityKind.Reply) Context.Reply else Context.Comment,
            )
        }
    }
}
