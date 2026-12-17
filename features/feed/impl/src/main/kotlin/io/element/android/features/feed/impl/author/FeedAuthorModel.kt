/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.author

import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.map
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedApplied
import io.element.android.libraries.feed.api.reconcile.FeedPageOf
import io.element.android.libraries.feed.api.reconcile.FeedPager
import io.element.android.libraries.feed.api.reconcile.FeedReconcile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

/**
 * An author's posts, or the person's own in every state (W12 § 6.6): the pager of the list, kept while the node lives, also under
 * another page. A re-read under a shown list puts the first page on top and keeps the older posts it didn't reach (W12 § 5).
 */
class FeedAuthorModel(
    author: String?,
    ownUserId: String,
    scope: CoroutineScope,
    private val service: FeedService,
    private val store: FeedStore,
) {
    /** `null`: the person's own page, also when it was opened as an author's (a liker, a commenter): own posts in every state, no actions. */
    val userId: String? = author?.takeUnless { it == ownUserId }

    val list: FeedListId = userId?.let(FeedListId::Author) ?: FeedListId.OwnPosts

    val pager = FeedPager(
        scope = scope,
        load = ::load,
        onFirst = ::applyFirst,
        onMore = { page -> store.appendPage(list, page.items, page.nextCursor) },
        hasKeptPage = { false },
    )

    private suspend fun load(cursor: String?, asked: Boolean): FeedResult<FeedPageOf<FeedPost>> {
        val result = if (userId == null) service.ownPosts(cursor, asked) else service.authorPosts(userId, cursor, asked)
        return result.map { FeedPageOf(it.items, it.nextCursor) }
    }

    private suspend fun applyFirst(page: FeedPageOf<FeedPost>, isReplace: Boolean): FeedApplied {
        val shown = store.list(list).first()
        if (isReplace || shown == null) {
            store.setPage(list, page.items, page.nextCursor)
            return FeedApplied(shown = page.items.size, nextCursor = page.nextCursor)
        }
        val result = FeedReconcile.author(
            shown = shown.posts,
            page = page.items,
            pageCursor = page.nextCursor,
            shownCursor = shown.nextCursor,
            id = { it.id },
            time = { it.createdAt },
        )
        store.upsertPosts(page.items)
        store.setList(list, result.list.map { it.id }, result.nextCursor)
        return FeedApplied(shown = result.list.size, nextCursor = result.nextCursor)
    }
}
