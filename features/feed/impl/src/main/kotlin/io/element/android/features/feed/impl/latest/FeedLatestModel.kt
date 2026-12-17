/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.map
import io.element.android.libraries.feed.api.model.FeedPage
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedApplied
import io.element.android.libraries.feed.api.reconcile.FeedPageOf
import io.element.android.libraries.feed.api.reconcile.FeedPager
import io.element.android.libraries.feed.api.reconcile.FeedReconcile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap

/**
 * What Latest keeps while Home lives, whichever tab shows (W12 § 5, A19-A21 § 7.2): its pager, the pinned post, the page kept on the
 * device. The tab's root leaves the composition when another tab is selected; this doesn't, so the list, the bottom row and a read on
 * its way stay. Its [scope] ends with Home.
 */
class FeedLatestModel(
    private val scope: CoroutineScope,
    private val service: FeedService,
    private val store: FeedStore,
    private val dispatchers: CoroutineDispatchers,
) {
    /** The pinned post of the last first page that was read; `null` when it had none. */
    private val _pinnedId = MutableStateFlow<String?>(null)
    val pinnedId: StateFlow<String?> = _pinnedId

    /** The page kept on the device, read once a first page failed: what the offline state shows. */
    private val _keptPage = MutableStateFlow<FeedPage?>(null)
    val keptPage: StateFlow<FeedPage?> = _keptPage

    /** Whether the placeholders draw a pinned card: never read here, or the last page had one (W12 § 5). */
    private val _expectsPinned = MutableStateFlow(true)
    val expectsPinned: StateFlow<Boolean> = _expectsPinned

    /**
     * Bumped when the list must show its top: a post the person just sent appears there, and a tap on the pill. Kept here, so a request
     * made while the composer covered the tab is still seen when the tab comes back.
     */
    private val _scrollRequests = MutableStateFlow(ScrollRequests(requested = 0, handled = 0))

    /** The latest request the list hasn't carried out yet, or `null`. A new Home starts with none, and counts again from there. */
    val scrollRequests: StateFlow<ScrollRequests> = _scrollRequests

    fun requestScrollToTop() = _scrollRequests.update { it.copy(requested = it.requested + 1) }

    /** The list went to its top for [request]. */
    fun scrolledToTop(request: Long) = _scrollRequests.update { it.copy(handled = maxOf(it.handled, request)) }

    /** The pinned post of each first page read, until it is applied: a page's own, never a newer read's. */
    private val pinnedOfPage = IdentityHashMap<FeedPageOf<FeedPost>, FeedPost?>()

    val pager = FeedPager(
        scope = scope,
        load = ::load,
        onFirst = ::applyFirst,
        onMore = { page -> store.appendPage(FeedListId.Latest, page.items, page.nextCursor) },
        hasKeptPage = { _keptPage.value != null },
    )

    /** Home is built: the first page is read now, so that the tab's first visit doesn't wait for it. */
    fun start() {
        scope.launch {
            // A post the person sends shows on top: the list goes there, so it is seen (W12 § 10.4). A row the store moved to a new key
            // (the old one was used already) is the same post, already refused: not a new one.
            var seen = store.pendingPosts.value.mapTo(HashSet()) { it.key }
            store.pendingPosts.collect { pending ->
                if (pending.any { it.key !in seen && it.delivery == FeedDelivery.Sending }) requestScrollToTop()
                seen = pending.mapTo(HashSet()) { it.key }
            }
        }
        scope.launch {
            val kept = withContext(dispatchers.io) { service.cachedFirstPage() }
            if (kept != null) _expectsPinned.value = kept.pinned != null
        }
        pager.loadFirst(asked = false)
    }

    private suspend fun load(cursor: String?, asked: Boolean): FeedResult<FeedPageOf<FeedPost>> {
        val result = service.latest(cursor, asked)
        if (cursor == null && result is FeedResult.Failure && _keptPage.value == null) {
            _keptPage.value = withContext(dispatchers.io) { service.cachedFirstPage() }
        }
        return result.map { page ->
            FeedPageOf(page.items, page.nextCursor).also { if (cursor == null) synchronized(pinnedOfPage) { pinnedOfPage[it] = page.pinned } }
        }
    }

    /** A load or a pull replaces the list and clears the pill; a re-read under a shown list reconciles it and keeps its cursor. */
    private suspend fun applyFirst(page: FeedPageOf<FeedPost>, isReplace: Boolean): FeedApplied {
        val pinned = synchronized(pinnedOfPage) { pinnedOfPage.remove(page) }
        pinned?.let { store.upsertPosts(listOf(it)) }
        _pinnedId.value = pinned?.id
        _expectsPinned.value = pinned != null
        _keptPage.value = null
        val items = page.items.filterNot { it.id == pinned?.id }
        return if (isReplace) {
            store.setPage(FeedListId.Latest, items, page.nextCursor)
            store.clearNewPosts()
            FeedApplied(shown = items.size, nextCursor = page.nextCursor)
        } else {
            val shown = store.list(FeedListId.Latest).first()
            val result = FeedReconcile.latest(
                shown = shown?.posts.orEmpty(),
                page = items,
                pageHasNext = page.nextCursor != null,
                id = { it.id },
                time = { it.createdAt },
            )
            // The cursor stays the old one; a page that was the whole list ends it.
            val cursor = page.nextCursor?.let { shown?.nextCursor }
            store.upsertPosts(items)
            store.setList(FeedListId.Latest, result.list.map { it.id }, cursor)
            store.addNewPosts(result.newer.map { it.id })
            FeedApplied(shown = result.list.size, nextCursor = cursor)
        }
    }
}

/** How many times the list was asked to show its top, and up to which request it did. */
data class ScrollRequests(val requested: Long, val handled: Long) {
    val pending: Long? get() = requested.takeIf { it > handled }
}
