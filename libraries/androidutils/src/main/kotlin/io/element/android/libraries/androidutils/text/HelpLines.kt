/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.text

import android.text.Spannable
import android.text.Spanned
import android.text.style.URLSpan
import androidx.core.text.getSpans

/**
 * The help lines an assistant names to a person in crisis, as links to the dialler (operator, 2026-12-29; the backend's `crisis.rs` holds the
 * text, iPhone has the same rule). Android's detector never links a number of three digits, takes «988 24/7» for one number in some regions,
 * and finds the Ukrainian line only where the region has numbers that long.
 *
 * «988» is a link only beside the directory's address or the Ukrainian line, which every such text names, so a flat's number stays words.
 */
internal fun Spannable.addHelpLineLinks() {
    UKRAINE.findAll(this).forEach { addLink(it.range, "tel:0800210160") }
    if (namesHelpLine(this)) UNITED_STATES.findAll(this).forEach { addLink(it.range, US_LINK) }
}

/**
 * The HTML drawn for an assistant's [body], with «988» as a link when the body names a help line. In a list the number and the address are
 * blocks of their own, and links are looked for block by block. [html] has no attributes, so whatever is found outside code, an address and
 * an international number is the line.
 */
fun linkHelpLinesInHtml(html: String, body: String): String {
    if (!namesHelpLine(body)) return html
    return SKIPPED_OR_UNITED_STATES.replace(html) { found ->
        if (found.value == US_NUMBER) """<a href="$US_LINK">$US_NUMBER</a>""" else found.value
    }
}

private fun namesHelpLine(text: CharSequence) = text.contains(DIRECTORY, ignoreCase = true) || UKRAINE.containsMatchIn(text)

/** Sets the link in place of the detector's number, unless the digits are a part of an address or of an international number. */
private fun Spannable.addLink(range: IntRange, url: String) {
    val found = getSpans<URLSpan>(range.first, range.last + 1)
    if (found.any { !it.url.startsWith("tel:") || it.url.startsWith("tel:+") }) return
    found.forEach(::removeSpan)
    setSpan(HelpLineSpan(url), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

private const val DIRECTORY = "findahelpline.com"
private const val US_NUMBER = "988"
private const val US_LINK = "tel:$US_NUMBER"

/** What may stand between a number's digits: a space, a no-break one, a narrow one, a hyphen, a no-break one. */
private const val GAP = """[ \u00A0\u202F\u2011-]"""
private const val NOTHING_BEFORE = """(?<![\p{L}\d+]|\d[-.,/])"""
private const val NOTHING_AFTER = """(?![\p{L}\d]|[-.,/]\d)"""

/** «050 988 12 34» is somebody's number, «24/7 988» is the line. */
private const val NO_DIGITS_BEFORE = """(?<!(?<!/)\d$GAP)"""
private val UKRAINE = Regex(NOTHING_BEFORE + "0800210160".toList().joinToString("$GAP?") + NOTHING_AFTER)
private val UNITED_STATES = Regex("$NOTHING_BEFORE$NO_DIGITS_BEFORE$US_NUMBER$NOTHING_AFTER")
private const val SKIPPED = """<code>[\s\S]*?</code>|[\w.:/-]*\w\.[a-zA-Z]{2,}/[^\s<]*|\+\d[\d \u00A0()-]*"""
private val SKIPPED_OR_UNITED_STATES = Regex("$SKIPPED|${UNITED_STATES.pattern}")
