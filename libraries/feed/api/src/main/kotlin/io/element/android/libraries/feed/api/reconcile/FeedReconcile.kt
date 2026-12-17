/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.reconcile

import io.element.android.libraries.feed.api.FeedResult

/**
 * A list read again under what is shown (W4 § 5.7, W12 § 5): pure functions of what is shown and what the page says. Items are told by
 * [id] and ordered by [time], newest first: both are the caller's, so nothing here reads a clock.
 */
object FeedReconcile {
    /**
     * Latest's first page read again while a list is shown. Posts get the page's values. Within the page's span a shown post it lacks is
     * dropped; below it, kept, unless the page was the whole list. A post newer than the newest shown goes to the pill, not into the list;
     * the others the page has are inserted. The cursor stays the old one: the caller keeps it.
     */
    fun <T, K : Comparable<K>> latest(
        shown: List<T>,
        page: List<T>,
        pageHasNext: Boolean,
        id: (T) -> String,
        time: (T) -> K,
    ): Latest<T> {
        val shownIds = shown.mapTo(HashSet(), id)
        val newestShown = shown.maxOfOrNull(time)
        val newer = page.filter { id(it) !in shownIds && newestShown != null && time(it) > newestShown }
        val oldestOnPage = page.minOfOrNull(time)
        val pageIds = page.mapTo(HashSet(), id)
        val kept = when {
            page.isEmpty() -> if (pageHasNext) shown else emptyList()
            !pageHasNext -> emptyList()
            else -> shown.filter { id(it) !in pageIds && oldestOnPage != null && time(it) < oldestOnPage }
        }
        val newerIds = newer.mapTo(HashSet(), id)
        val list = (page.filter { id(it) !in newerIds } + kept).sortedByDescending(time)
        return Latest(list, newer)
    }

    data class Latest<T>(val list: List<T>, val newer: List<T>)

    /**
     * An author's page read again: the page on top as it is, then the shown items older than its oldest (none when the page was the
     * whole list). The cursor is the old one when some stayed, else the page's.
     */
    fun <T, K : Comparable<K>> author(
        shown: List<T>,
        page: List<T>,
        pageCursor: String?,
        shownCursor: String?,
        id: (T) -> String,
        time: (T) -> K,
    ): Author<T> {
        if (page.isEmpty() && pageCursor != null) return Author(shown, shownCursor)
        val oldestOnPage = page.minOfOrNull(time)
        val pageIds = page.mapTo(HashSet(), id)
        val kept = if (pageCursor == null || oldestOnPage == null) {
            emptyList()
        } else {
            shown.filter { id(it) !in pageIds && time(it) < oldestOnPage }
        }
        return Author(page + kept, if (kept.isEmpty()) pageCursor else shownCursor)
    }

    data class Author<T>(val list: List<T>, val nextCursor: String?)

    /**
     * Comments read again from the start, page after page, until the last shown one is reached, the cursor ends, or [maxPages] pages were
     * read; the list is what was read, sorted by [id] (UUIDv7: by time). Any failure is the answer, so what is shown stays.
     */
    suspend fun <T> rereadUntil(
        lastShownId: String?,
        read: suspend (cursor: String?) -> FeedResult<Page<T>>,
        id: (T) -> String,
        maxPages: Int = MAX_PAGES_IN_A_ROW,
    ): FeedResult<Page<T>> {
        val items = LinkedHashMap<String, T>()
        var cursor: String? = null
        repeat(maxPages) {
            val page = when (val result = read(cursor)) {
                is FeedResult.Failure -> return result
                is FeedResult.Success -> result.value
            }
            page.items.forEach { items[id(it)] = it }
            cursor = page.nextCursor
            val isReached = lastShownId == null || page.items.any { id(it) >= lastShownId }
            if (cursor == null || isReached) return FeedResult.Success(Page(items.values.sortedBy(id), cursor))
        }
        return FeedResult.Success(Page(items.values.sortedBy(id), cursor))
    }

    data class Page<T>(val items: List<T>, val nextCursor: String?)

    /** W12 § 5: at most this many pages that show nothing new are read in a row; then the next waits for a tap. */
    const val MAX_PAGES_IN_A_ROW = 10
}
