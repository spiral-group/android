/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.activity

import io.element.android.libraries.feed.api.FeedPageSize
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.map
import io.element.android.libraries.feed.api.model.FeedActivityEntry
import io.element.android.libraries.feed.api.model.FeedActivityPage
import io.element.android.libraries.feed.api.reconcile.FeedApplied
import io.element.android.libraries.feed.api.reconcile.FeedPageOf
import io.element.android.libraries.feed.api.reconcile.FeedPager
import io.element.android.libraries.feed.api.reconcile.FeedReconcile
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The person's activity (W12 § 6.7): likes, comments and replies on their posts, newest first, 20 a page; the rows are this page's.
 *
 * A first page with something unread marks it seen up to the newest entry the server sent, a kind this build leaves out included, and
 * the server's answer is the bell's count; the dots stay on screen until the next first page. A like group that moved keeps its id: the
 * row shown wins on a later page. Whether the «From Spiral» row shows is one notice read: a failed read shows it.
 */
class FeedActivityModel(
    private val scope: CoroutineScope,
    private val service: FeedService,
    private val store: FeedStore,
) {
    private val _entries = MutableStateFlow<ImmutableList<FeedActivityEntry>?>(null)

    /** `null` until a first page was read. */
    val entries: StateFlow<ImmutableList<FeedActivityEntry>?> = _entries

    private val _hasNotices = MutableStateFlow(false)

    /** The person has a notice, or it couldn't be read: the «From Spiral» row shows. */
    val hasNotices: StateFlow<Boolean> = _hasNotices

    /** Where the next page reads from, as the pager last had it: what a re-read under the list keeps. */
    @Volatile
    private var cursor: String? = null

    /** The last first page as the server sent it, for the seen mark. */
    @Volatile
    private var firstPage: FeedActivityPage? = null

    val pager = FeedPager(
        scope = scope,
        load = { cursor, asked ->
            service.activity(cursor, FeedPageSize.ACTIVITY, asked).map { page ->
                if (cursor == null) firstPage = page
                FeedPageOf(page.items, page.nextCursor)
            }
        },
        onFirst = { page, isReplace ->
            val shown = _entries.value
            val rows = if (isReplace || shown == null) {
                cursor = page.nextCursor
                page.items.distinctBy { it.id }
            } else {
                // Read again under what the person scrolled: the first page on top, the rows below it and the cursor stay (W12 § 5).
                val result = FeedReconcile.author(
                    shown = shown,
                    page = page.items,
                    pageCursor = page.nextCursor,
                    shownCursor = cursor,
                    id = { it.id },
                    time = { it.at },
                )
                cursor = result.nextCursor
                result.list.distinctBy { it.id }
            }
            _entries.value = rows.toImmutableList()
            recordList()
            firstPage?.let(::markSeen)
            FeedApplied(shown = rows.size, nextCursor = cursor)
        },
        onMore = { page ->
            cursor = page.nextCursor
            val held = _entries.value.orEmpty()
            val seen = held.mapTo(HashSet()) { it.id }
            val added = page.items.filter { seen.add(it.id) }
            _entries.value = (held + added).toImmutableList()
            recordList()
            added.size
        },
        hasKeptPage = { false },
    )

    /** Reads whether the person has any notice, once a page opens. */
    fun readNotices() {
        scope.launch {
            when (val result = service.notices(cursor = null, limit = FeedPageSize.BADGE, asked = false)) {
                is FeedResult.Success -> {
                    store.setUnread(activity = null, notices = result.value.unread)
                    _hasNotices.value = result.value.items.isNotEmpty() || result.value.unread > 0
                }
                // "Couldn't check" is not "none": the row shows, and the notices page says what it can
                is FeedResult.Failure -> _hasNotices.value = true
            }
        }
    }

    /** Unread notices shown elsewhere keep the row, as a notice read on its own page is still a notice. */
    fun onNoticesUnread(unread: Int?) {
        if (unread != null && unread > 0) _hasNotices.value = true
    }

    /** The store holds the list's ids, so that what the sync says changed is read again while the page shows. */
    private fun recordList() = store.setList(FeedListId.Activity, _entries.value.orEmpty().map { it.id }, cursor)

    private fun markSeen(page: FeedActivityPage) {
        store.setUnread(activity = page.unread, notices = null)
        if (page.unread == 0) return
        scope.launch {
            // A failure leaves the count as the page said; the next first page tries again
            service.markActivitySeen(page.newestAt).getOrNull()?.let { store.setUnread(activity = it, notices = null) }
        }
    }
}
