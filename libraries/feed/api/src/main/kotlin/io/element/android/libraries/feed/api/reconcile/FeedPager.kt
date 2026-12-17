/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.reconcile

import androidx.compose.runtime.Immutable
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedReread
import io.element.android.libraries.feed.api.FeedResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One page as a list's read answered it. */
data class FeedPageOf<T>(val items: List<T>, val nextCursor: String?)

/** What a first page did to the list. */
data class FeedApplied(
    /** Rows on screen now. */
    val shown: Int,
    /** Where the next page reads from: the page's on a replace, the old one when a reconcile kept it. */
    val nextCursor: String?,
)

@Immutable
data class FeedPagerState(
    val first: FeedFirstPage,
    val more: FeedMoreRow,
    /** A pull over a shown list. */
    val isRefreshing: Boolean,
)

@Immutable
sealed interface FeedFirstPage {
    data object Loading : FeedFirstPage

    data object Shown : FeedFirstPage

    /** Nothing answered, and the page kept on the device shows. */
    data object Offline : FeedFirstPage

    /** The feed is off. */
    data object Unavailable : FeedFirstPage

    /** Nothing to show. Never "empty": empty is a [Shown] list with no rows and no cursor. */
    data class Failed(val error: FeedError) : FeedFirstPage
}

/** The bottom row. */
@Immutable
sealed interface FeedMoreRow {
    data object Idle : FeedMoreRow

    data object Loading : FeedMoreRow

    /** A button: `screen_agent_activity_load_more_failed`. */
    data class Failed(val error: FeedError) : FeedMoreRow

    /** Ten pages in a row showed nothing: a button, `action_load_more`. */
    data object Paused : FeedMoreRow

    data object Exhausted : FeedMoreRow
}

/** What a screen says in a snackbar; only ever for a read the person asked for. */
enum class FeedPagerNotice {
    /** `screen_feed_slow_down`: over the read window. What was shown stays. */
    SlowDown,

    /** `screen_feed_refresh_failed`: what was shown stays. */
    RefreshFailed,
}

/**
 * A list's first page and the pages after it (A19-A21 § 7.2, W12 §§ 5, 10.3), for Latest, an author, own posts, comments, activity,
 * likers and notices: they differ only in [load], [onFirst] and [onMore]. No Compose, no clock: time is the [scope]'s.
 *
 * The first page and the next page are **two jobs**, each with its own generation, so an answer of an older one is dropped and a
 * re-read never leaves the bottom row loading for good (W12 § 12.1). A first page that replaces the list cancels the next page; one that
 * reconciles keeps it going, and its answer is appended through [onMore]'s dedupe.
 *
 * @param T a row of the list.
 * @param scope the presenter's or the node's: the reads end with it.
 * @param load reads a page from `cursor` (`null` is the first); `asked` whether the person asked for it.
 * @param onFirst sets the list from a first page: `isReplace` for a load or a pull, `false` for a re-read under a shown list.
 * @param onMore appends a next page, dropping what the list already holds, and answers how many rows became visible.
 * @param hasKeptPage whether a page kept on the device can show when the first page failed.
 */
class FeedPager<T>(
    private val scope: CoroutineScope,
    private val load: suspend (cursor: String?, asked: Boolean) -> FeedResult<FeedPageOf<T>>,
    private val onFirst: suspend (page: FeedPageOf<T>, isReplace: Boolean) -> FeedApplied,
    private val onMore: suspend (page: FeedPageOf<T>) -> Int,
    private val hasKeptPage: () -> Boolean,
) {
    private val lock = Any()

    /** Applies one answer at a time, after its generation is checked. */
    private val applying = Mutex()

    private var firstGeneration = 0L
    private var firstJob: Job? = null
    private var moreGeneration = 0L
    private var moreJob: Job? = null

    /** Where the next page reads from. */
    private var cursor: String? = null

    private val _state = MutableStateFlow(FeedPagerState(FeedFirstPage.Loading, FeedMoreRow.Idle, isRefreshing = false))
    val state: StateFlow<FeedPagerState> = _state

    private val _notices = MutableSharedFlow<FeedPagerNotice>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val notices: SharedFlow<FeedPagerNotice> = _notices

    /** A load or a pull: the first page replaces the list. A newer call drops what an older one answers. */
    fun loadFirst(asked: Boolean) {
        startFirst(asked, isReread = false)
    }

    /** Retry on a failed first page: the person asked for it. */
    fun retryFirst() = loadFirst(asked = true)

    /** The list shows again (the tab, the foreground): a first page that didn't load is read again; a shown one isn't. */
    fun onShown() {
        val isLoaded = synchronized(lock) { _state.value.first == FeedFirstPage.Shown || firstJob?.isActive == true }
        if (!isLoaded) loadFirst(asked = false)
    }

    /** The store's re-read of a stale list: under a shown list it reconciles, silently. Overtaken by a newer read, it [FeedReread.Failed]. */
    suspend fun reread(): FeedReread = startFirst(asked = false, isReread = true).await()

    /**
     * The bottom row came into view, or was tapped ([asked]). Dropped while a page is on its way, at the end, or while no list shows; a
     * re-read of the first page doesn't stop it.
     */
    fun loadMore(asked: Boolean) {
        val from = synchronized(lock) {
            val current = _state.value
            when {
                current.first != FeedFirstPage.Shown -> return
                current.more == FeedMoreRow.Loading || current.more == FeedMoreRow.Exhausted -> return
                else -> cursor ?: return
            }
        }
        startMore(from, asked)
    }

    private fun startFirst(asked: Boolean, isReread: Boolean): CompletableDeferred<FeedReread> {
        val done = CompletableDeferred<FeedReread>()
        synchronized(lock) {
            val generation = ++firstGeneration
            firstJob?.cancel()
            val first = _state.value.first
            val isOverShown = first == FeedFirstPage.Shown
            _state.update {
                it.copy(
                    first = if (isOverShown || first == FeedFirstPage.Offline) first else FeedFirstPage.Loading,
                    isRefreshing = asked && isOverShown,
                )
            }
            val job = scope.launch { done.complete(readFirst(generation, asked, isReconcile = isReread && isOverShown)) }
            // Cancelled by a newer one, or never started on a scope that is gone: answered all the same, so no caller waits for good.
            job.invokeOnCompletion { done.complete(if (scope.isActive) FeedReread.Failed else FeedReread.Gone) }
            firstJob = job
        }
        return done
    }

    private suspend fun readFirst(generation: Long, asked: Boolean, isReconcile: Boolean): FeedReread {
        val result = load(null, asked)
        return applying.withLock {
            if (generation != synchronized(lock) { firstGeneration }) return FeedReread.Failed
            when (result) {
                is FeedResult.Success -> {
                    applyFirst(result.value, isReconcile)
                    FeedReread.Read
                }
                is FeedResult.Failure -> {
                    applyFirstFailure(result.error, asked)
                    FeedReread.Failed
                }
            }
        }
    }

    private suspend fun applyFirst(page: FeedPageOf<T>, isReconcile: Boolean) {
        val applied = onFirst(page, !isReconcile)
        val readOnFrom = synchronized(lock) {
            val more = _state.value.more
            // A reconcile that kept the cursor lets the next page go on.
            val isKept = isReconcile && applied.nextCursor == cursor
            if (!isKept) {
                moreGeneration++
                moreJob?.cancel()
                cursor = applied.nextCursor
            }
            _state.update {
                it.copy(
                    first = FeedFirstPage.Shown,
                    more = if (isKept) {
                        more
                    } else if (cursor == null) {
                        FeedMoreRow.Exhausted
                    } else {
                        FeedMoreRow.Idle
                    },
                    isRefreshing = false,
                )
            }
            // A first page that shows nothing isn't the end while it has a cursor.
            cursor.takeIf { !isKept && applied.shown == 0 }
        }
        // The first page is one of the ten in a row.
        if (readOnFrom != null) startMore(readOnFrom, asked = false, pages = FeedReconcile.MAX_PAGES_IN_A_ROW - 1)
    }

    private fun applyFirstFailure(error: FeedError, asked: Boolean) {
        val isOverShown = synchronized(lock) { _state.value.first == FeedFirstPage.Shown }
        val first = when {
            error == FeedError.Unavailable -> FeedFirstPage.Unavailable
            isOverShown -> FeedFirstPage.Shown
            hasKeptPage() -> FeedFirstPage.Offline
            else -> FeedFirstPage.Failed(error)
        }
        synchronized(lock) { _state.update { it.copy(first = first, isRefreshing = false) } }
        if (asked && first == FeedFirstPage.Shown) {
            _notices.tryEmit(if (error is FeedError.RateLimited) FeedPagerNotice.SlowDown else FeedPagerNotice.RefreshFailed)
        }
    }

    private fun startMore(from: String, asked: Boolean, pages: Int = FeedReconcile.MAX_PAGES_IN_A_ROW) = synchronized(lock) {
        val generation = ++moreGeneration
        moreJob?.cancel()
        _state.update { it.copy(more = FeedMoreRow.Loading) }
        moreJob = scope.launch { readOn(generation, from, asked, pages) }
    }

    /** Pages until one shows something, the cursor ends, a read fails, or [pages] in a row showed nothing. */
    private suspend fun readOn(generation: Long, from: String, asked: Boolean, pages: Int) {
        var next = from
        repeat(pages) { index ->
            val result = load(next, asked && index == 0)
            val step = applying.withLock {
                if (generation != synchronized(lock) { moreGeneration }) return
                applyMore(result, asked)
            }
            when (step) {
                ReadOn.Stop -> return
                // An old or malformed cursor: from the start.
                ReadOn.Restart -> return loadFirst(asked = false)
                is ReadOn.Next -> next = step.cursor
            }
        }
        synchronized(lock) { if (generation == moreGeneration) setMore(FeedMoreRow.Paused) }
    }

    private suspend fun applyMore(result: FeedResult<FeedPageOf<T>>, asked: Boolean): ReadOn = when (result) {
        is FeedResult.Failure -> if (result.error == FeedError.InvalidCursor) {
            setMore(FeedMoreRow.Idle)
            ReadOn.Restart
        } else {
            setMore(FeedMoreRow.Failed(result.error))
            if (asked && result.error is FeedError.RateLimited) _notices.tryEmit(FeedPagerNotice.SlowDown)
            ReadOn.Stop
        }
        is FeedResult.Success -> {
            val visible = onMore(result.value)
            val cursorAfter = result.value.nextCursor
            synchronized(lock) { cursor = cursorAfter }
            when {
                cursorAfter == null -> ReadOn.Stop.also { setMore(FeedMoreRow.Exhausted) }
                visible > 0 -> ReadOn.Stop.also { setMore(FeedMoreRow.Idle) }
                else -> ReadOn.Next(cursorAfter)
            }
        }
    }

    private fun setMore(more: FeedMoreRow) = synchronized(lock) { _state.update { it.copy(more = more) } }

    private sealed interface ReadOn {
        data object Stop : ReadOn

        data object Restart : ReadOn

        data class Next(val cursor: String) : ReadOn
    }
}
