/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.activity

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.aFeedCoreFactory
import io.element.android.features.feed.impl.aRealFeedStore
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.latest.Settling
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.model.FeedActivityEntry
import io.element.android.libraries.feed.api.model.FeedActivityKind
import io.element.android.libraries.feed.api.model.FeedActivityPage
import io.element.android.libraries.feed.api.model.FeedNoticePage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.impl.store.DefaultFeedStore
import io.element.android.libraries.feed.test.A_FEED_TIME
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.aFeedNotice
import io.element.android.libraries.feed.test.anActivityEntry
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class FeedActivityPresenterTest {
    private val noNotices: suspend (String?, Int, Boolean) -> FeedResult<FeedNoticePage> = { _, _, _ ->
        FeedResult.Success(FeedNoticePage(persistentListOf(), null, unread = 0))
    }

    // No stale truth: a failed read is its error with Retry, never "nothing yet"

    @Test
    fun `a failed first page is its error with Retry, and Retry reads again`() = runTest {
        var result: FeedResult<FeedActivityPage> = FeedResult.Failure(FeedError.Server(500))
        val service = FakeFeedService(activityResult = { _, _, _ -> result }, noticesResult = noNotices)
        test(service) {
            val failed = settled()
            assertThat(failed.content).isEqualTo(FeedActivityContent.Failed)
            assertThat(failed.more).isEqualTo(FeedMoreRow.Exhausted)
            result = FeedResult.Success(page(unread = 0))
            failed.eventSink(FeedActivityEvent.Retry)
            assertThat(settled().content).isEqualTo(FeedActivityContent.Shown(isEmpty = true))
        }
        test(FakeFeedService(activityResult = { _, _, _ -> FeedResult.Failure(FeedError.Unavailable) }, noticesResult = noNotices)) {
            assertThat(settled().content).isEqualTo(FeedActivityContent.Unavailable)
        }
    }

    // W12 § 6.7: the seen mark goes up to the newest entry the server sent, and the bell takes the server's count

    @Test
    fun `a first page with something unread is marked seen up to the raw page's newest entry, and the bell takes the answer`() = runTest {
        val newest = A_FEED_TIME + 5.minutes
        val seenUpTo = mutableListOf<Instant?>()
        val service = FakeFeedService(
            activityResult = { _, _, _ -> FeedResult.Success(page(anActivityEntry(), unread = 3, newestAt = newest)) },
            markActivitySeenResult = {
                seenUpTo += it
                FeedResult.Success(0)
            },
            noticesResult = noNotices,
        )
        val store = aRealFeedStore(backgroundScope, service)
        test(service, store) {
            val shown = settled()
            assertThat(seenUpTo).containsExactly(newest)
            assertThat(store.activityUnread.value).isEqualTo(0)
            // The dots stay on screen until the next first page
            assertThat(shown.entries.single().isUnread).isTrue()
        }
    }

    @Test
    fun `nothing unread is never marked, and a refused mark leaves the page's count`() = runTest {
        // markActivitySeen isn't set: a call fails the test
        val service =
            FakeFeedService(activityResult = { _, _, _ -> FeedResult.Success(page(anActivityEntry(isUnread = false), unread = 0)) }, noticesResult = noNotices)
        test(service) { settled() }
        val refusing = FakeFeedService(
            activityResult = { _, _, _ -> FeedResult.Success(page(anActivityEntry(), unread = 2)) },
            markActivitySeenResult = { FeedResult.Failure(FeedError.Transport) },
            noticesResult = noNotices,
        )
        val store = aRealFeedStore(backgroundScope, refusing)
        test(refusing, store) {
            settled()
            assertThat(store.activityUnread.value).isEqualTo(2)
        }
    }

    // The tap rule, and "couldn't check" is not "none"

    @Test
    fun `From Spiral shows with a notice or when the read failed, never without notices or without the notices' page`() = runTest {
        val activity: suspend (String?, Int, Boolean) -> FeedResult<FeedActivityPage> = { _, _, _ -> FeedResult.Success(page(unread = 0)) }
        test(FakeFeedService(activityResult = activity, noticesResult = noNotices)) {
            assertThat(settled().notices).isNull()
        }
        val oneNotice = FakeFeedService(activityResult = activity, noticesResult = { _, limit, _ ->
            assertThat(limit).isEqualTo(1)
            FeedResult.Success(FeedNoticePage(persistentListOf(aFeedNotice()), null, unread = 1))
        })
        test(oneNotice) {
            assertThat(settled().notices).isEqualTo(FeedActivityNoticesRow(unread = 1))
        }
        val failing = FakeFeedService(activityResult = activity, noticesResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) })
        test(failing) {
            assertThat(settled().notices).isNotNull()
        }
        test(oneNotice, pages = FeedPages.BUILT.copy(notices = false)) {
            assertThat(settled().notices).isNull()
        }
    }

    // The pager cap: ten pages that add nothing in a row, then a tap

    @Test
    fun `pages that add nothing are read past, ten at most, then the bottom row waits for a tap`() = runTest {
        var reads = 0
        val service = FakeFeedService(
            activityResult = { cursor, _, _ ->
                reads++
                FeedResult.Success(if (cursor == null) page(anActivityEntry(isUnread = false), unread = 0, next = "c0") else page(unread = 0, next = "c$reads"))
            },
            noticesResult = noNotices,
        )
        test(service) {
            val shown = settled()
            shown.eventSink(FeedActivityEvent.LoadMore(asked = false))
            val paused = settled()
            assertThat(paused.more).isEqualTo(FeedMoreRow.Paused)
            assertThat(reads).isEqualTo(11)
            paused.eventSink(FeedActivityEvent.LoadMore(asked = true))
            settled()
            assertThat(reads).isEqualTo(21)
        }
    }

    @Test
    fun `a like group that moved keeps the row shown, and a sensitive entry is shown on Show`() = runTest {
        val like = anActivityEntry(kind = FeedActivityKind.Like, isUnread = false)
        val comment = anActivityEntry(kind = FeedActivityKind.Comment, commentId = "c1", preview = "so true", isUnread = false).copy(isSensitive = true)
        val service = FakeFeedService(
            activityResult = { cursor, _, _ ->
                FeedResult.Success(if (cursor == null) page(like, comment, unread = 0, next = "c1") else page(like.copy(total = 9), unread = 0))
            },
            noticesResult = noNotices,
        )
        test(service) {
            settled().eventSink(FeedActivityEvent.LoadMore(asked = true))
            val more = settled()
            assertThat(more.entries.map { it.id }).containsExactly(like.id, comment.id).inOrder()
            assertThat(more.entries.first().total).isEqualTo(1)
            more.eventSink(FeedActivityEvent.Reveal(comment.id))
            assertThat(settled().revealed).containsExactly(comment.id)
        }
    }

    @Test
    fun `From Spiral stays when the activity can't be read, notices are not activity`() = runTest {
        val service = FakeFeedService(
            activityResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) },
            noticesResult = { _, _, _ -> FeedResult.Success(FeedNoticePage(persistentListOf(aFeedNotice()), null, unread = 2)) },
        )
        test(service) {
            val failed = settled()
            assertThat(failed.content).isEqualTo(FeedActivityContent.Failed)
            assertThat(failed.notices).isEqualTo(FeedActivityNoticesRow(unread = 2))
        }
    }

    @Test
    fun `read again while the list shows, the rows stay and the new ones are marked seen`() = runTest {
        val older = anActivityEntry(kind = FeedActivityKind.Comment, commentId = "c1", isUnread = false)
        val newer = anActivityEntry(kind = FeedActivityKind.Reply, commentId = "c2").copy(at = A_FEED_TIME + 5.minutes)
        var first = page(older, unread = 0)
        val seenUpTo = mutableListOf<Instant?>()
        val service = FakeFeedService(
            activityResult = { _, _, _ -> FeedResult.Success(first) },
            markActivitySeenResult = {
                seenUpTo += it
                FeedResult.Success(0)
            },
            noticesResult = noNotices,
        )
        val cores = aFeedCoreFactory()
        val store = aRealFeedStore(backgroundScope, service, cores)
        test(service, store) {
            assertThat(settled().entries.map { it.id }).containsExactly(older.id)
            assertThat(seenUpTo).isEmpty()
            first = page(newer, older, unread = 1)
            // What the stream would do: the list is stale while it shows
            cores.latest.markEverythingStale()
            val reread = settled()
            assertThat(reread.entries.map { it.id }).containsExactly(newer.id, older.id).inOrder()
            assertThat(seenUpTo).containsExactly(newer.at)
        }
    }

    private fun page(
        vararg entries: FeedActivityEntry,
        unread: Int,
        next: String? = null,
        newestAt: Instant? = entries.maxOfOrNull { it.at },
    ) = FeedActivityPage(persistentListOf(*entries), next, unread, newestAt)

    private suspend fun TestScope.test(
        service: FakeFeedService,
        store: DefaultFeedStore = aRealFeedStore(backgroundScope, service),
        pages: FeedPages = FeedPages.BUILT,
        block: suspend Settling<FeedActivityState>.() -> Unit,
    ) {
        val model = FeedActivityModel(backgroundScope, service, store)
        FeedActivityPresenter(model, store, SnackbarDispatcher(), pages)
            .testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) { Settling(this, this@test).block() }
    }
}
