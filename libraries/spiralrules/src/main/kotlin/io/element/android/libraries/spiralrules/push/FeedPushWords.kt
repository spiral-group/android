/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

import io.element.android.libraries.spiralrules.feed.FeedAuthorName

/** One person of a feed activity entry, as `GET /feed/activity` names them. */
data class FeedPushActor(
    val mxid: String,
    val name: String?,
    val nameWithheld: Boolean,
)

/** The part of a feed activity entry that names a push (W1 § 2.1). */
data class FeedPushEntry(
    val kind: String,
    val actors: List<FeedPushActor>,
    val total: Int,
    val preview: String?,
    val sensitive: Boolean,
)

/**
 * The words that name a feed push; `null` from [of] is the push kind's generic words. A [name] of `null` is withheld and drawn as
 * `screen_feed_author_withheld_name`: the MXID would give it away.
 */
sealed interface FeedPushWords {
    val name: String?

    /** `screen_feed_activity_liked_one`, no subtitle. */
    data class LikedOne(override val name: String?) : FeedPushWords

    /** `screen_feed_activity_liked_many` with `screen_feed_activity_others(others)`, no subtitle. */
    data class LikedMany(override val name: String?, val others: Int) : FeedPushWords

    /** `screen_feed_activity_quote(name, preview)`, the subtitle `screen_feed_activity_{comment,reply}_context`. */
    data class Quote(override val name: String?, val preview: String, val context: Context) : FeedPushWords

    enum class Context(val key: String) {
        Comment("screen_feed_activity_comment_context"),
        Reply("screen_feed_activity_reply_context"),
    }

    companion object {
        fun of(entry: FeedPushEntry): FeedPushWords? {
            if (entry.sensitive) return null
            val actor = entry.actors.firstOrNull() ?: return null
            val name = FeedAuthorName.of(actor.mxid, actor.name, actor.nameWithheld)
            return when (entry.kind) {
                "like" -> if (entry.total - 1 > 0) LikedMany(name, entry.total - 1) else LikedOne(name)
                "comment" -> quote(name, entry.preview, Context.Comment)
                "reply" -> quote(name, entry.preview, Context.Reply)
                else -> null
            }
        }

        private fun quote(name: String?, preview: String?, context: Context): Quote? {
            if (preview.isNullOrEmpty()) return null
            return Quote(name, preview, context)
        }
    }
}
