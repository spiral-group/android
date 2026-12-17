/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** How what was picked together goes out (W3 § 8.2). */
object AlbumSplit {
    /** The most pictures an album holds. */
    const val MAX_ITEMS = 10

    enum class MediaKind { Photo, Video, Other }

    sealed interface Send {
        /** One event, with the caption and the reply. */
        data class Album(val items: IntRange) : Send

        /** The first one has the caption and the reply; the ones after it have neither. */
        data class Single(val item: Int, val isFirst: Boolean) : Send
    }

    fun plan(items: List<MediaKind>): List<Send> = if (items.size in 2..MAX_ITEMS && items.none { it == MediaKind.Other }) {
        listOf(Send.Album(items.indices))
    } else {
        items.indices.map { Send.Single(it, isFirst = it == 0) }
    }
}
