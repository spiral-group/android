/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.notices

import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPageSize
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.map
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.reconcile.FeedApplied
import io.element.android.libraries.feed.api.reconcile.FeedPageOf
import io.element.android.libraries.feed.api.reconcile.FeedPager
import io.element.android.libraries.feed.api.reconcile.FeedReconcile
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * «From Spiral» (W12 § 6.8): the moderation's statements about the person's posts, comments and account, and the receipts and decisions
 * of their reports, newest first, 20 a page, the full text in place. A notice is marked read when its row appears, one request at a time
 * per notice: the server's yes (or its "not found": not the person's any more) makes it read; a failure leaves it unread, to be tried at
 * its next appearance. The bell's count is then the server's again, read once the marks settle.
 */
@OptIn(FlowPreview::class)
class FeedNoticesModel(
    private val scope: CoroutineScope,
    private val service: FeedService,
    private val store: FeedStore,
) {
    private val _notices = MutableStateFlow<ImmutableList<FeedNotice>?>(null)

    /** `null` until a first page was read. */
    val notices: StateFlow<ImmutableList<FeedNotice>?> = _notices

    @Volatile
    private var cursor: String? = null

    /** The notices being marked read now. */
    private val marking = ConcurrentHashMap.newKeySet<String>()

    /** A mark that the server took: the count is read again once they stop coming. */
    private val marked = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch {
            marked.debounce(BADGE_DELAY_MS).collect {
                service.notices(
                    cursor = null,
                    limit = FeedPageSize.BADGE,
                    asked = false
                ).getOrNull()?.let { store.setUnread(activity = null, notices = it.unread) }
            }
        }
    }

    val pager = FeedPager(
        scope = scope,
        load = { cursor, asked ->
            service.notices(cursor, FeedPageSize.NOTICES, asked).map { page ->
                if (cursor == null) store.setUnread(activity = null, notices = page.unread)
                FeedPageOf(page.items, page.nextCursor)
            }
        },
        onFirst = { page, isReplace ->
            val shown = _notices.value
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
                    time = { it.createdAt },
                )
                cursor = result.nextCursor
                result.list.distinctBy { it.id }
            }
            _notices.value = rows.toImmutableList()
            recordList()
            FeedApplied(shown = rows.size, nextCursor = cursor)
        },
        onMore = { page ->
            cursor = page.nextCursor
            val held = _notices.value.orEmpty()
            val seen = held.mapTo(HashSet()) { it.id }
            val added = page.items.filter { seen.add(it.id) }
            _notices.value = (held + added).toImmutableList()
            recordList()
            added.size
        },
        hasKeptPage = { false },
    )

    /** The notice's row appeared: marked read once the server says so, one request at a time. */
    fun markRead(id: String) {
        val notice = _notices.value?.firstOrNull { it.id == id } ?: return
        if (notice.isRead || !marking.add(id)) return
        scope.launch {
            try {
                val result = service.markNoticeRead(id)
                if (result is FeedResult.Success || result.errorOrNull() == FeedError.NotFound) {
                    _notices.update { list -> list?.map { if (it.id == id) it.copy(isRead = true) else it }?.toImmutableList() }
                    marked.tryEmit(Unit)
                }
            } finally {
                marking.remove(id)
            }
        }
    }

    /** The store holds the list's ids, so that what the sync says changed is read again while the page shows. */
    private fun recordList() = store.setList(FeedListId.Notices, _notices.value.orEmpty().map { it.id }, cursor)

    private companion object {
        const val BADGE_DELAY_MS = 500L
    }
}
