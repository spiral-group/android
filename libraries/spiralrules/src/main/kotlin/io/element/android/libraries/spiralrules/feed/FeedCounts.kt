/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.feed

/** The numbers of the feed that aren't written in full. */
object FeedCounts {
    private const val BADGE_MAXIMUM = 99
    private const val PILL_MAXIMUM = 99
    private const val SECONDS_IN_MINUTE = 60
    private const val SECONDS_IN_HOUR = 3600

    /** The text of a badge; null for none. */
    fun badge(unread: Int): String? = when {
        unread <= 0 -> null
        unread > BADGE_MAXIMUM -> "$BADGE_MAXIMUM+"
        else -> unread.toString()
    }

    /** The pill of new posts; null for none. The count stops at 99, so 99 already means "many". */
    fun newPosts(count: Int): NewPosts? = when {
        count <= 0 -> null
        count >= PILL_MAXIMUM -> NewPosts.Many
        else -> NewPosts.Count(count)
    }

    /** "Try again in N minutes", at least one. */
    fun waitMinutes(seconds: Int): Int = ceilDiv(seconds, SECONDS_IN_MINUTE).coerceAtLeast(1)

    /** "Try again in N hours"; null when there is no time to name. */
    fun waitHours(seconds: Int?): Int? = seconds?.takeIf { it > 0 }?.let { ceilDiv(it, SECONDS_IN_HOUR) }

    /** A wait this long is the day's limit of posts rather than a pause between two. */
    fun isDailyCap(retryAfterSeconds: Int): Boolean = retryAfterSeconds > SECONDS_IN_HOUR

    private fun ceilDiv(seconds: Int, unit: Int) = seconds / unit + if (seconds % unit > 0) 1 else 0

    sealed interface NewPosts {
        data class Count(val count: Int) : NewPosts
        data object Many : NewPosts
    }
}
