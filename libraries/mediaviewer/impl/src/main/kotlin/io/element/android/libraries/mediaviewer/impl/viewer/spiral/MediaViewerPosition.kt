/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

/**
 * Where the page on screen sits among the loaded media, oldest first: "2 of 14" (W10 § 6.1). The viewer's list is newest
 * first and drawn reversed, and pages that are still loading count for nothing; the layout direction changes neither.
 */
data class MediaViewerPosition(val number: Int, val count: Int) {
    companion object {
        /**
         * @param isMedia for each page of the viewer's list, newest first, whether it is a media page (not a loader or a failure).
         * @param currentIndex the page on screen.
         * @return null when the page on screen isn't a media page.
         */
        fun of(isMedia: List<Boolean>, currentIndex: Int): MediaViewerPosition? {
            if (isMedia.getOrNull(currentIndex) != true) return null
            val count = isMedia.count { it }
            val newerMedia = isMedia.subList(0, currentIndex).count { it }
            return MediaViewerPosition(number = count - newerMedia, count = count)
        }
    }
}
