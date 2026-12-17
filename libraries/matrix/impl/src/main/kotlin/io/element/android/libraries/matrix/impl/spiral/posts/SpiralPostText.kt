/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

/**
 * Text from a post as the SDK takes it: every lone surrogate replaced by U+FFFD, as Swift's string marshalling hands iOS's text over, so
 * the SDK decides on the same input for both apps. UniFFI's Kotlin converter refuses a lone surrogate (`CodingErrorAction.REPORT`), so
 * without this a frame with `"\ud800"` in its method or arguments would throw before the SDK saw it. The text itself when it has none.
 */
internal fun String.wellFormed(): String {
    val first = firstLoneSurrogate()
    if (first < 0) return this
    val out = StringBuilder(length).append(this, 0, first)
    var i = first
    while (i < length) {
        val c = this[i]
        if (c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) {
            out.append(c).append(this[i + 1])
            i += 2
        } else {
            out.append(if (c.isSurrogate()) REPLACEMENT else c)
            i += 1
        }
    }
    return out.toString()
}

private const val REPLACEMENT = '\uFFFD'

private fun String.firstLoneSurrogate(): Int {
    var i = 0
    while (i < length) {
        val c = this[i]
        if (c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) {
            i += 2
        } else if (c.isSurrogate()) {
            return i
        } else {
            i += 1
        }
    }
    return -1
}
