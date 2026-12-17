/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeVideo

/** The pages fetched ahead (W10 § 6.1): two on either side of the one the pager settled on. */
object MediaViewerPrefetch {
    const val RADIUS = 2

    /** The indices of the pages to fetch, around [settled], within a list of [size] pages. */
    fun window(settled: Int, size: Int, radius: Int = RADIUS): IntRange {
        if (size <= 0) return IntRange.EMPTY
        val centre = settled.coerceIn(0, size - 1)
        return (centre - radius).coerceAtLeast(0)..(centre + radius).coerceAtMost(size - 1)
    }

    /**
     * Whether a page in the window is fetched now (operator, 2026-11-27: «Відео наперед лише по Wi-Fi»): pictures and files
     * always; a video ahead of a swipe only on an unmetered network, and on a metered one when its page is reached.
     */
    fun fetchesAhead(mimeType: String?, isSettled: Boolean, isMetered: Boolean): Boolean =
        isSettled || !isMetered || !mimeType.isMimeTypeVideo()

    /** Of the pages fetched before ([previous] pager keys), those that left the window ([current]) and are let go. */
    fun leaving(previous: Set<Long>, current: Set<Long>): Set<Long> = previous - current
}
