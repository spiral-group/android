/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.feed

/** A person's name as every feed list shows it. */
object FeedAuthorName {
    /** Null for a withheld name, which is drawn as `screen_feed_author_withheld_name`: the MXID would give it away. */
    fun of(userId: String, name: String?, isWithheld: Boolean): String? = when {
        isWithheld -> null
        name.isNullOrEmpty() -> userId.removePrefix("@").substringBefore(':').ifEmpty { userId }
        else -> name
    }
}
