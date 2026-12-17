/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.likers

import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.map
import io.element.android.libraries.feed.api.model.FeedLiker
import io.element.android.libraries.feed.api.reconcile.FeedApplied
import io.element.android.libraries.feed.api.reconcile.FeedPageOf
import io.element.android.libraries.feed.api.reconcile.FeedPager
import io.element.android.libraries.feed.api.reconcile.FeedReconcile
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Who liked a post (W12 § 6.7), newest first, 30 a page, each person once: the rows are this page's, not the store's. A page whose
 * people are all blocked or seen shows nothing, and the pager reads past it, ten pages at most.
 */
class FeedLikersModel(
    val postId: String,
    scope: CoroutineScope,
    private val service: FeedService,
    /** Whether the person blocks this MXID now. */
    private val isBlocked: (String) -> Boolean,
) {
    private val _likers = MutableStateFlow<ImmutableList<FeedLiker>?>(null)

    /** Where the next page reads from, as the pager last had it: what a re-read under the list keeps. */
    @Volatile
    private var cursor: String? = null

    /** `null` until a first page was read. */
    val likers: StateFlow<ImmutableList<FeedLiker>?> = _likers

    val pager = FeedPager(
        scope = scope,
        load = { cursor, asked -> service.likers(postId, cursor, asked).map { FeedPageOf(it.items, it.nextCursor) } },
        onFirst = { page, isReplace ->
            val rows = page.items.distinctBy { it.author.userId }
            val shown = _likers.value
            if (isReplace || shown == null) {
                _likers.value = rows.toImmutableList()
                cursor = page.nextCursor
                FeedApplied(shown = rows.count { !isBlocked(it.author.userId) }, nextCursor = page.nextCursor)
            } else {
                // Read again under what the person scrolled: the first page on top, the rows below it and the cursor stay (W12 § 5).
                val result = FeedReconcile.author(
                    shown = shown,
                    page = rows,
                    pageCursor = page.nextCursor,
                    shownCursor = cursor,
                    id = { it.author.userId },
                    time = { it.likedAt },
                )
                val seen = HashSet<String>()
                val merged = result.list.filter { seen.add(it.author.userId) }
                _likers.value = merged.toImmutableList()
                cursor = result.nextCursor
                FeedApplied(shown = merged.count { !isBlocked(it.author.userId) }, nextCursor = result.nextCursor)
            }
        },
        onMore = { page ->
            cursor = page.nextCursor
            val held = _likers.value.orEmpty()
            val seen = held.mapTo(HashSet()) { it.author.userId }
            val added = page.items.filter { seen.add(it.author.userId) }
            _likers.value = (held + added).toImmutableList()
            added.count { !isBlocked(it.author.userId) }
        },
        hasKeptPage = { false },
    )
}
