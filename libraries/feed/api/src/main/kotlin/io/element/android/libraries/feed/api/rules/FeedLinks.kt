/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.rules

import android.text.Spanned
import android.text.style.URLSpan
import android.text.util.Linkify
import io.element.android.libraries.androidutils.text.LinkifyHelper

/** A link in a post's or a comment's text: the characters [start] until [end] open [url]. The text itself never changes. */
data class FeedLink(val start: Int, val end: Int, val url: String)

/**
 * W12 § 11.2: http(s) only. Android's web pattern alone links too much (a host inside `@alice:spiral.md`, a bare IP address) and gives a
 * bare host `http://`, so a match is kept only when the text as written starts with `http://` or `https://` (that text is the URL), or
 * when it has no `://`, doesn't follow `@`, `:`, `/` or `.`, and its host isn't an IP address (then the URL is `https://` and the text).
 * A post's text is someone else's: no other scheme is ever opened from it.
 */
object FeedLinks {
    private val afterRefused = setOf('@', ':', '/', '.')
    private val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    fun find(text: String): List<FeedLink> {
        val spanned = LinkifyHelper.linkify(text, Linkify.WEB_URLS) as? Spanned ?: return emptyList()
        return spanned.getSpans(0, spanned.length, URLSpan::class.java)
            .map { spanned.getSpanStart(it) to spanned.getSpanEnd(it) }
            .sortedBy { it.first }
            .mapNotNull { (start, end) -> link(text, start, end) }
    }

    private fun link(text: String, start: Int, end: Int): FeedLink? {
        val written = text.substring(start, end)
        val url = when {
            written.startsWith("http://", ignoreCase = true) || written.startsWith("https://", ignoreCase = true) -> written
            "://" in written -> return null
            start > 0 && text[start - 1] in afterRefused -> return null
            isAddress(written) -> return null
            else -> "https://$written"
        }
        return FeedLink(start, end, url)
    }

    private fun isAddress(written: String): Boolean {
        val host = written.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        return host.startsWith('[') || ipv4.matches(host)
    }
}
