/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.link

import android.text.SpannableString
import android.text.Spanned
import android.text.style.URLSpan
import android.util.Patterns
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.androidutils.text.LinkifyHelper
import io.element.android.libraries.core.extensions.containsRtLOverride
import io.element.android.libraries.matrix.api.core.RoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import io.element.android.wysiwyg.link.Link

/**
 * iOS's check of a link whose text names something else (`PhishingDetector.swift`), so that both apps warn about the same links
 * (operator, 2026-11-27, W2 § 15 Q5). Upstream compared only the hosts, so `[https://spiral.md/@bank](https://spiral.md/@thief)` passed:
 *
 * - text that is a person's id, or a room's alias, must point at that very person or room, by a Spiral link or matrix.to;
 * - text that is a link must be the same link, whole, unless the app's own detector makes that URL of the text;
 * - any other text is a label, and is not checked.
 *
 * A URL with a right-to-left override stays refused, as upstream does.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultLinkChecker::class])
class SpiralLinkChecker(
    private val permalinkParser: PermalinkParser,
) : LinkChecker {
    override fun isSafe(link: Link): Boolean = !link.url.containsRtLOverride() && !isPhishingAttempt(link.text, link.url)

    private fun isPhishingAttempt(displayString: String, url: String): Boolean {
        // A lookalike of "." can hide one
        val text = displayString.replace('﹒', '.')
        val linkLength = linkLength(text)
        val userId = userIdRegex.find(text)?.takeIf { linkLength <= it.value.length }
        val alias = aliasRegex.find(text)?.takeIf { linkLength <= it.value.length }
        return when {
            userId != null -> userId.value == text.lowercase().trimOutside(USER_ID_CHARACTERS) &&
                (permalinkParser.parse(url) as? PermalinkData.UserLink)?.userId?.value != userId.value
            alias != null -> alias.value == text.lowercase().trimOutside(ALIAS_CHARACTERS) &&
                ((permalinkParser.parse(url) as? PermalinkData.RoomLink)?.roomIdOrAlias as? RoomIdOrAlias.Alias)?.roomAlias?.value != alias.value
            // A URL whose escapes aren't UTF-8 decodes to nothing on iOS, which then differs from any text
            linkLength > 0 -> !opensWhatItSays(displayString, url) &&
                text.sanitizedLink().lowercase().trimOutside(URL_CHARACTERS) != url.sanitizedLink().lowercase().percentDecoded()
            else -> false
        }
    }

    /**
     * Whether the app's own detector makes this very URL of this very text, as it does of an address that a person wrote. Such a link can't
     * name one thing and open another, whatever its scheme (`http://` for a bare domain, `mailto:`), its letters or its escapes are.
     */
    private fun opensWhatItSays(text: String, url: String): Boolean {
        val detected = LinkifyHelper.linkify(SpannableString(text)) as? Spanned ?: return false
        val span = detected.getSpans(0, detected.length, URLSpan::class.java).singleOrNull() ?: return false
        return span.url == url && detected.getSpanStart(span) == 0 && detected.getSpanEnd(span) == detected.length
    }

    private companion object {
        const val HOMESERVER = "[A-Z0-9]+((\\.|-)[A-Z0-9]+)*(:[0-9]{2,5})?"
        val userIdRegex = Regex("""@[\x21-\x39\x3B-\x7F]+:$HOMESERVER""", RegexOption.IGNORE_CASE)
        val aliasRegex = Regex("#[A-Z0-9._%#@=+-]+:$HOMESERVER", RegexOption.IGNORE_CASE)
        const val USER_ID_CHARACTERS = "abcdefghijklmnopqrstuvwxyz0123456789._=-/@:"
        const val ALIAS_CHARACTERS = "abcdefghijklmnopqrstuvwxyz0123456789!$&‘()*+/;=?@[]-._:#"

        // What may stand in a URL, as iOS's urlAllowedCharacters: unreserved, sub-delims, and what separates the parts; no "%", as there
        const val URL_CHARACTERS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~!$&'()*+,;=:@/?#[]"
    }
}

private fun String.trimOutside(allowed: String) = trim { it !in allowed }

/** iOS's `asSanitizedLink`: a scheme when there is none, and no punctuation at the end but a closing bracket. */
private fun String.sanitizedLink(): String {
    var link = if ("://" in this) this else "https://$this"
    while (link.isNotEmpty() && link.last() != ')' && link.last().isPunctuation()) link = link.dropLast(1)
    return link
}

private fun Char.isPunctuation() = when (Character.getType(this).toByte()) {
    Character.CONNECTOR_PUNCTUATION,
    Character.DASH_PUNCTUATION,
    Character.START_PUNCTUATION,
    Character.END_PUNCTUATION,
    Character.INITIAL_QUOTE_PUNCTUATION,
    Character.FINAL_QUOTE_PUNCTUATION,
    Character.OTHER_PUNCTUATION -> true
    else -> false
}

/**
 * Where a link starts in [text], as iOS's NSDataDetector reads it, and how long it is; 0 when there is none. What it was measured to find
 * (macOS 27, 2026-11-27): any `scheme://…`; `mailto:`, `tel:` and `sms:` without slashes, but not `spiral:@a`, `javascript:` or `data:`; a bare
 * domain. Where the two can't agree is in DECISIONS.md (2026-11-27, Links): a bare domain of a TLD its list doesn't have (`.md`, `.dev`), and
 * where a detected link ends.
 */
internal fun linkLength(text: String): Int {
    val candidates = listOfNotNull(
        schemeLinkRegex.find(text)?.let { it.range.first to it.value.length },
        Patterns.WEB_URL.matcher(text).takeIf { it.find() }
            // A bare IP address isn't a link to iOS
            ?.takeUnless { Patterns.IP_ADDRESS.matcher(it.group()).matches() }
            ?.let { it.start() to it.group().length },
    )
    return candidates.minByOrNull { it.first }?.second ?: 0
}

private val schemeLinkRegex = Regex("""(?i)\b(?:[a-z][a-z0-9+.-]*://|(?:mailto|tel|sms):)\S+""")

/** iOS's `removingPercentEncoding`: an escape that isn't two hex digits stays as it is, and bytes that aren't UTF-8 give nothing. */
internal fun String.percentDecoded(): String? {
    val bytes = java.io.ByteArrayOutputStream()
    var i = 0
    while (i < length) {
        val hex = escapeAt(i)
        if (hex != null) {
            bytes.write(hex)
            i += 3
        } else {
            bytes.write(this[i].toString().toByteArray(Charsets.UTF_8))
            i++
        }
    }
    return try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes.toByteArray()))
            .toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        null
    }
}

/** The byte of a `%` escape at [index], when two hex digits follow it. */
private fun String.escapeAt(index: Int): Int? {
    if (this[index] != '%' || index + 2 > lastIndex) return null
    return substring(index + 1, index + 3).takeIf { digits -> digits.all { it.isHexDigit() } }?.toInt(16)
}

private fun Char.isHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
