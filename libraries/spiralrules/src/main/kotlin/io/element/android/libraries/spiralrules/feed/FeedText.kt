/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.feed

import java.text.Normalizer

/**
 * The texts a person writes in the feed and their limits, which the server sets.
 *
 * @property maximum the longest text, in code points.
 * @property counterFrom the length from which the counter shows.
 */
enum class FeedTextKind(val maximum: Int, val counterFrom: Int) {
    Post(maximum = 5000, counterFrom = 4500),
    Comment(maximum = 1000, counterFrom = 900),

    /** The words of a report, which may be left out. */
    ReportDetail(maximum = 1000, counterFrom = 900);

    fun isPostable(length: Int): Boolean = length <= maximum && (length > 0 || this == ReportDetail)

    /** Null well below the limit. */
    fun counter(length: Int): FeedTextCounter? = when {
        length > maximum -> FeedTextCounter.Over(length - maximum)
        length >= counterFrom -> FeedTextCounter.Left(maximum - length)
        else -> null
    }
}

sealed interface FeedTextCounter {
    data class Left(val count: Int) : FeedTextCounter
    data class Over(val count: Int) : FeedTextCounter
}

object FeedText {
    // Unicode White_Space, which the server trims. String.trim() is close but takes U+001C–001F and leaves U+0085.
    private val whiteSpace = buildSet {
        addAll('\u0009'..'\u000D')
        addAll(listOf(' ', '\u0085', '\u00A0', '\u1680'))
        addAll('\u2000'..'\u200A')
        addAll(listOf('\u2028', '\u2029', '\u202F', '\u205F', '\u3000'))
    }

    /** The length as the server counts it (`normalise_text`, `post.rs`), in code points. The text itself is sent as typed. */
    fun length(text: String): Int {
        val normalised = Normalizer.normalize(text.replace("\r\n", "\n").replace('\r', '\n'), Normalizer.Form.NFKC)
            .filter { !it.isISOControl() || it == '\n' || it == '\t' }
            .trim { it in whiteSpace }
        return normalised.codePointCount(0, normalised.length)
    }
}
