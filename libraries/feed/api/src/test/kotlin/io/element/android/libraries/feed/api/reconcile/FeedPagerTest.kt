/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.reconcile

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedReread
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.test.FeedVectors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedPagerTest {
    @Test
    fun `reading on past pages that show nothing`() = runTest {
        val cases = (FeedVectors.block("readOn") as JsonArray).map { it as JsonObject }
        assertThat(cases).hasSize(4)
        cases.forEach { case ->
            // Each page: how many rows it shows and whether it has a cursor; "fails" fails.
            val pages = when (val pages = case.getValue("pages")) {
                is JsonArray -> pages.map { page ->
                    if (page is JsonArray) (page[0] as JsonPrimitive).int to (page[1] as JsonPrimitive).boolean else null
                }
                else -> null
            }
            val list = Lists(this)
            var reads = 0
            list.loads = { cursor ->
                if (cursor == null) {
                    FeedResult.Success(FeedPageOf(listOf(1), "c0"))
                } else {
                    val page = if (pages == null) 0 to true else pages[reads]
                    reads++
                    page?.let { (shown, hasCursor) -> FeedResult.Success(FeedPageOf(List(shown) { 100 + it }, "c$reads".takeIf { hasCursor })) }
                        ?: FeedResult.Failure(FeedError.Transport)
                }
            }
            list.pager.loadFirst(asked = false)
            runCurrent()
            list.pager.loadMore(asked = false)
            runCurrent()
            val expected = when (case.getValue("loadMore").let { (it as JsonPrimitive).content }) {
                "idle" -> if ((case.getValue("paused") as JsonPrimitive).boolean) FeedMoreRow.Paused else FeedMoreRow.Idle
                "exhausted" -> FeedMoreRow.Exhausted
                "failed" -> FeedMoreRow.Failed(FeedError.Transport)
                else -> error("unknown")
            }
            assertThat(reads).isEqualTo((case.getValue("reads") as JsonPrimitive).int)
            assertThat(list.pager.state.value.more).isEqualTo(expected)
        }
    }

    @Test
    fun `a paused row reads on when tapped`() = runTest {
        val list = Lists(this)
        list.loads = { cursor -> FeedResult.Success(FeedPageOf(if (cursor == null) listOf(1) else emptyList(), "c")) }
        list.pager.loadFirst(asked = false)
        runCurrent()
        list.pager.loadMore(asked = false)
        runCurrent()
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Paused)
        list.loads = { FeedResult.Success(FeedPageOf(listOf(7), null)) }
        list.pager.loadMore(asked = true)
        runCurrent()
        assertThat(list.items).containsExactly(1, 7).inOrder()
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Exhausted)
    }

    @Test
    fun `a re-read during a next page neither cancels it nor sets the bottom row`() = runTest {
        val list = Lists(this)
        list.loads = { FeedResult.Success(FeedPageOf(listOf(9, 8), "c1")) }
        list.pager.loadFirst(asked = false)
        runCurrent()
        val next = CompletableDeferred<FeedResult<FeedPageOf<Int>>>()
        list.loads = { cursor -> if (cursor == null) FeedResult.Success(FeedPageOf(listOf(10, 9, 8), "c9")) else next.await() }
        list.pager.loadMore(asked = false)
        runCurrent()
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Loading)

        val reread = async { list.pager.reread() }
        runCurrent()
        assertThat(reread.await()).isEqualTo(FeedReread.Read)
        assertThat(list.replaces).isEqualTo(1)
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Loading)

        next.complete(FeedResult.Success(FeedPageOf(listOf(7), null)))
        runCurrent()
        assertThat(list.items).containsExactly(10, 9, 8, 7).inOrder()
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Exhausted)
    }

    @Test
    fun `a first page that replaces the list drops the next page on its way`() = runTest {
        val list = Lists(this)
        list.loads = { FeedResult.Success(FeedPageOf(listOf(9, 8), "c1")) }
        list.pager.loadFirst(asked = false)
        runCurrent()
        val next = CompletableDeferred<FeedResult<FeedPageOf<Int>>>()
        list.loads = { cursor -> if (cursor == null) FeedResult.Success(FeedPageOf(listOf(12, 11), "c2")) else next.await() }
        list.pager.loadMore(asked = false)
        runCurrent()

        list.pager.loadFirst(asked = true)
        runCurrent()
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Idle)
        next.complete(FeedResult.Success(FeedPageOf(listOf(7), null)))
        runCurrent()
        assertThat(list.items).containsExactly(12, 11).inOrder()
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Idle)
    }

    @Test
    fun `an older first page's answer is dropped`() = runTest {
        val list = Lists(this)
        val slow = CompletableDeferred<FeedResult<FeedPageOf<Int>>>()
        // A request that answers though its caller went: only the generation drops it.
        list.loads = { withContext(NonCancellable) { slow.await() } }
        list.pager.loadFirst(asked = false)
        runCurrent()
        list.loads = { FeedResult.Success(FeedPageOf(listOf(2), null)) }
        list.pager.loadFirst(asked = true)
        runCurrent()
        slow.complete(FeedResult.Success(FeedPageOf(listOf(1), null)))
        runCurrent()
        assertThat(list.items).containsExactly(2)
    }

    @Test
    fun `an old cursor reads the first page again`() = runTest {
        val list = Lists(this)
        list.loads = { cursor ->
            if (cursor == null) FeedResult.Success(FeedPageOf(listOf(9), "old")) else FeedResult.Failure(FeedError.InvalidCursor)
        }
        list.pager.loadFirst(asked = false)
        runCurrent()
        list.pager.loadMore(asked = false)
        runCurrent()
        assertThat(list.firstReads).isEqualTo(2)
        assertThat(list.replaces).isEqualTo(2)
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Idle)
    }

    @Test
    fun `the bottom row asks once, and not before a list shows`() = runTest {
        val list = Lists(this)
        val first = CompletableDeferred<FeedResult<FeedPageOf<Int>>>()
        list.loads = { cursor -> if (cursor == null) first.await() else CompletableDeferred<FeedResult<FeedPageOf<Int>>>().await() }
        list.pager.loadFirst(asked = false)
        runCurrent()
        list.pager.loadMore(asked = false)
        runCurrent()
        assertThat(list.moreReads).isEqualTo(0)

        first.complete(FeedResult.Success(FeedPageOf(listOf(9), "c")))
        runCurrent()
        list.pager.loadMore(asked = false)
        list.pager.loadMore(asked = false)
        runCurrent()
        assertThat(list.moreReads).isEqualTo(1)
    }

    @Test
    fun `a failed first page is read again when the list shows, a shown one is not`() = runTest {
        val list = Lists(this)
        list.loads = { FeedResult.Failure(FeedError.Transport) }
        list.pager.loadFirst(asked = false)
        runCurrent()
        assertThat(list.pager.state.value.first).isEqualTo(FeedFirstPage.Failed(FeedError.Transport))

        list.loads = { FeedResult.Success(FeedPageOf(listOf(1), null)) }
        list.pager.onShown()
        runCurrent()
        assertThat(list.pager.state.value.first).isEqualTo(FeedFirstPage.Shown)
        list.pager.onShown()
        runCurrent()
        assertThat(list.firstReads).isEqualTo(2)
    }

    @Test
    fun `a failed read is never an empty list`() = runTest {
        val list = Lists(this)
        list.loads = { FeedResult.Failure(FeedError.Server(500)) }
        list.pager.loadFirst(asked = false)
        runCurrent()
        assertThat(list.pager.state.value.first).isEqualTo(FeedFirstPage.Failed(FeedError.Server(500)))
        assertThat(list.replaces).isEqualTo(0)

        // With a page kept on the device: offline, which shows it.
        val kept = Lists(this, hasKeptPage = true)
        kept.loads = { FeedResult.Failure(FeedError.Transport) }
        kept.pager.loadFirst(asked = false)
        runCurrent()
        assertThat(kept.pager.state.value.first).isEqualTo(FeedFirstPage.Offline)
    }

    @Test
    fun `over a shown list a failure keeps it, and only the feed being off replaces it`() = runTest {
        val list = Lists(this)
        val notices = mutableListOf<FeedPagerNotice>()
        backgroundScope.launch { list.pager.notices.toList(notices) }
        list.loads = { FeedResult.Success(FeedPageOf(listOf(3, 2), "c")) }
        list.pager.loadFirst(asked = false)
        runCurrent()

        list.loads = { FeedResult.Failure(FeedError.RateLimited(null)) }
        list.pager.loadFirst(asked = true)
        runCurrent()
        assertThat(list.pager.state.value.first).isEqualTo(FeedFirstPage.Shown)
        assertThat(list.pager.state.value.isRefreshing).isFalse()
        list.loads = { FeedResult.Failure(FeedError.Server(502)) }
        list.pager.loadFirst(asked = true)
        runCurrent()
        // A re-read nobody asked for fails silently.
        assertThat(list.pager.reread()).isEqualTo(FeedReread.Failed)
        assertThat(list.items).containsExactly(3, 2).inOrder()
        assertThat(notices).containsExactly(FeedPagerNotice.SlowDown, FeedPagerNotice.RefreshFailed).inOrder()

        list.loads = { FeedResult.Failure(FeedError.Unavailable) }
        list.pager.loadFirst(asked = true)
        runCurrent()
        assertThat(list.pager.state.value.first).isEqualTo(FeedFirstPage.Unavailable)
    }

    @Test
    fun `a pull over a shown list refreshes it and replaces it`() = runTest {
        val list = Lists(this)
        list.loads = { FeedResult.Success(FeedPageOf(listOf(1), "c")) }
        list.pager.loadFirst(asked = false)
        runCurrent()
        val pull = CompletableDeferred<FeedResult<FeedPageOf<Int>>>()
        list.loads = { pull.await() }
        list.pager.loadFirst(asked = true)
        runCurrent()
        assertThat(list.pager.state.value).isEqualTo(FeedPagerState(FeedFirstPage.Shown, FeedMoreRow.Idle, isRefreshing = true))
        pull.complete(FeedResult.Success(FeedPageOf(listOf(2, 1), null)))
        runCurrent()
        assertThat(list.pager.state.value).isEqualTo(FeedPagerState(FeedFirstPage.Shown, FeedMoreRow.Exhausted, isRefreshing = false))
        assertThat(list.items).containsExactly(2, 1).inOrder()
    }

    @Test
    fun `an empty first page counts as one of the ten in a row`() = runTest {
        val list = Lists(this)
        list.loads = { FeedResult.Success(FeedPageOf(emptyList(), "c")) }
        list.pager.loadFirst(asked = false)
        runCurrent()
        assertThat(list.firstReads + list.moreReads).isEqualTo(10)
        assertThat(list.pager.state.value.more).isEqualTo(FeedMoreRow.Paused)
    }

    @Test
    fun `a re-read on a scope that is gone answers at once`() = runTest {
        val gone = CoroutineScope(Job().apply { cancel() } + StandardTestDispatcher(testScheduler))
        val pager = FeedPager<Int>(
            scope = gone,
            load = { _, _ -> error("nothing may be read") },
            onFirst = { _, _ -> error("nothing may be set") },
            onMore = { error("nothing may be added") },
            hasKeptPage = { false },
        )
        val reread = async { pager.reread() }
        runCurrent()
        assertThat(reread.isCompleted).isTrue()
        assertThat(reread.await()).isEqualTo(FeedReread.Gone)
    }

    /** A list that a test reads by script: `loads` answers each read; replaces set it, reconciles merge newest first, pages append. */
    private class Lists(scope: TestScope, hasKeptPage: Boolean = false) {
        var loads: suspend (cursor: String?) -> FeedResult<FeedPageOf<Int>> = { error("no read expected") }
        val items = mutableListOf<Int>()
        var replaces = 0
        var firstReads = 0
        var moreReads = 0

        val pager = FeedPager<Int>(
            scope = scope.backgroundScope as CoroutineScope,
            load = { cursor, _ ->
                if (cursor == null) firstReads++ else moreReads++
                loads(cursor)
            },
            onFirst = { page, isReplace ->
                if (isReplace) {
                    replaces++
                    items.clear()
                    items += page.items
                    FeedApplied(items.size, page.nextCursor)
                } else {
                    val merged = (page.items + items).distinct().sortedDescending()
                    items.clear()
                    items += merged
                    // The reconcile keeps the cursor of the list.
                    FeedApplied(items.size, cursorKept)
                }
            },
            onMore = { page ->
                val added = page.items.filterNot { it in items }
                items += added
                added.size
            },
            hasKeptPage = { hasKeptPage },
        )

        /** What a reconcile answers: the list's own cursor. */
        val cursorKept: String? get() = "c1"
    }
}
