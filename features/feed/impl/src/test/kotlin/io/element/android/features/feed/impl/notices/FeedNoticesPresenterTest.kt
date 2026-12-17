/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.notices

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.aRealFeedStore
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.latest.Settling
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.model.FeedNoticePage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.impl.store.DefaultFeedStore
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.aFeedNotice
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class FeedNoticesPresenterTest {
    // No stale truth: a failed read is its error with Retry, never "no notices"

    @Test
    fun `a failed first page is its error with Retry, and Retry reads again`() = runTest {
        var result: FeedResult<FeedNoticePage> = FeedResult.Failure(FeedError.Transport)
        test(FakeFeedService(noticesResult = { _, _, _ -> result })) {
            val failed = settled()
            assertThat(failed.content).isEqualTo(FeedNoticesContent.Failed)
            assertThat(failed.notices).isEmpty()
            result = FeedResult.Success(page(aFeedNotice(isRead = true), unread = 0))
            failed.eventSink(FeedNoticesEvent.Retry)
            val shown = settled()
            assertThat(shown.content).isEqualTo(FeedNoticesContent.Shown(isEmpty = false))
            assertThat(shown.notices.map { it.id }).containsExactly("notice-1")
        }
        test(FakeFeedService(noticesResult = { _, _, _ -> FeedResult.Failure(FeedError.Unavailable) })) {
            assertThat(settled().content).isEqualTo(FeedNoticesContent.Unavailable)
        }
    }

    // W12 § 6.8: read when its row appears, once at a time; read on the server's yes or its "not found"; a failure is tried again

    @Test
    fun `a notice is marked read once while its mark is on its way, and is read on the server's yes`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        val marks = mutableListOf<String>()
        val service = FakeFeedService(
            noticesResult = { _, limit, _ -> FeedResult.Success(page(aFeedNotice(id = "n1"), unread = if (limit == 1) 0 else 1)) },
            markNoticeReadResult = {
                marks += it
                answer.await()
            },
        )
        val store = aRealFeedStore(backgroundScope, service)
        val scheduler = testScheduler
        test(service, store) {
            val shown = settled()
            assertThat(store.noticesUnread.value).isEqualTo(1)
            shown.eventSink(FeedNoticesEvent.Appeared("n1"))
            shown.eventSink(FeedNoticesEvent.Appeared("n1"))
            assertThat(settled().notices.single().isRead).isFalse()
            assertThat(marks).containsExactly("n1")
            answer.complete(FeedResult.Success(Unit))
            assertThat(settled().notices.single().isRead).isTrue()
            // The bell's count is the server's again, read once the marks settle
            scheduler.advanceTimeBy(1.seconds)
            settled()
            assertThat(store.noticesUnread.value).isEqualTo(0)
        }
    }

    @Test
    fun `a failed mark leaves it unread to be tried at its next appearance, and not found is read`() = runTest {
        var result: FeedResult<Unit> = FeedResult.Failure(FeedError.Transport)
        var marks = 0
        val service = FakeFeedService(
            noticesResult = { _, _, _ -> FeedResult.Success(page(aFeedNotice(id = "n1"), unread = 1)) },
            markNoticeReadResult = {
                marks++
                result
            },
        )
        test(service) {
            settled().eventSink(FeedNoticesEvent.Appeared("n1"))
            val failed = settled()
            assertThat(failed.notices.single().isRead).isFalse()
            result = FeedResult.Failure(FeedError.NotFound)
            failed.eventSink(FeedNoticesEvent.Appeared("n1"))
            val read = settled()
            assertThat(read.notices.single().isRead).isTrue()
            assertThat(marks).isEqualTo(2)
            read.eventSink(FeedNoticesEvent.Appeared("n1"))
            settled()
            assertThat(marks).isEqualTo(2)
        }
    }

    // The pager cap

    @Test
    fun `pages that add nothing are read past, ten at most, then the bottom row waits for a tap`() = runTest {
        var reads = 0
        val service = FakeFeedService(noticesResult = { cursor, _, _ ->
            reads++
            FeedResult.Success(if (cursor == null) page(aFeedNotice(isRead = true), unread = 0, next = "c0") else page(unread = 0, next = "c$reads"))
        })
        test(service) {
            settled().eventSink(FeedNoticesEvent.LoadMore(asked = false))
            assertThat(settled().more).isEqualTo(FeedMoreRow.Paused)
            assertThat(reads).isEqualTo(11)
        }
    }

    private fun page(vararg notices: FeedNotice, unread: Int, next: String? = null) = FeedNoticePage(persistentListOf(*notices), next, unread)

    private suspend fun TestScope.test(
        service: FakeFeedService,
        store: DefaultFeedStore = aRealFeedStore(backgroundScope, service),
        block: suspend Settling<FeedNoticesState>.() -> Unit,
    ) {
        val model = FeedNoticesModel(backgroundScope, service, store)
        FeedNoticesPresenter(model, store, SnackbarDispatcher(), FeedPages.BUILT)
            .testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) { Settling(this, this@test).block() }
    }
}
