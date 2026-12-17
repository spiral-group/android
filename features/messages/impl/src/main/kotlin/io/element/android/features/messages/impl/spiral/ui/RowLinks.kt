/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import android.text.SpannableString
import android.text.Spanned
import android.text.style.URLSpan
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.libraries.androidutils.text.LinkifyHelper
import io.element.android.wysiwyg.link.Link
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * The links of a text message, in the order they appear, as the text draws them: its own links, then whatever the text view would turn
 * into one. A row reached with TalkBack is one element, so each becomes an action of its own (W3 § 15.5); a tap on one goes through the
 * same check as a finger's. It works on a copy: the model's text is never changed. Rows ask for it only while TalkBack is on.
 */
internal fun linksIn(content: TimelineItemEventContent): ImmutableList<Link> {
    if (content !is TimelineItemTextBasedContent) return persistentListOf()
    val text = LinkifyHelper.linkify(SpannableString(content.formattedBody)) as? Spanned ?: return persistentListOf()
    return text.getSpans(0, text.length, URLSpan::class.java)
        .sortedBy { text.getSpanStart(it) }
        .map { span -> Link(url = span.url, text = text.subSequence(text.getSpanStart(span), text.getSpanEnd(span)).toString()) }
        .distinct()
        .toImmutableList()
}
