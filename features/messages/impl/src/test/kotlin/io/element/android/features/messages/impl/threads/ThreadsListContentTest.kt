/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.threads

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.aTimelineItemContentFactory
import io.element.android.features.messages.impl.messagesummary.FakeMessageSummaryFormatter
import io.element.android.features.messages.impl.threads.list.ThreadsListContent
import io.element.android.features.messages.impl.threads.list.ThreadsListEvent
import io.element.android.features.messages.impl.threads.list.ThreadsListPresenter
import io.element.android.features.messages.impl.threads.list.aThreadListItem
import io.element.android.features.messages.impl.threads.list.threadsListContent
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.room.threads.ThreadListItem
import io.element.android.libraries.matrix.api.room.threads.ThreadListPaginationStatus
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.threads.FakeThreadsListService
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/**
 * What the threads list shows, as iOS 1.0.3 (decision 357, `RoomThreadListScreenModels.content`): the page was blank until it had a
 * thread, whatever had happened. A failed read stays until Retry: it neither reads as the end of the list nor reads again by itself.
 */
class ThreadsListContentTest {
    private val more = ThreadListPaginationStatus.Idle(hasMoreToLoad = true)
    private val end = ThreadListPaginationStatus.Idle(hasMoreToLoad = false)
    private val loading = ThreadListPaginationStatus.Loading

    @Test
    fun `the rule, iOS's vectors`() {
        // Rows win over everything; a failure over the end; the end is empty; anything else is still loading
        assertThat(threadsListContent(hasThreads = true, hasFailedToLoad = true, status = end)).isEqualTo(ThreadsListContent.List)
        assertThat(threadsListContent(hasThreads = true, hasFailedToLoad = false, status = loading)).isEqualTo(ThreadsListContent.List)
        assertThat(threadsListContent(hasThreads = false, hasFailedToLoad = true, status = end)).isEqualTo(ThreadsListContent.Failed)
        assertThat(threadsListContent(hasThreads = false, hasFailedToLoad = true, status = more)).isEqualTo(ThreadsListContent.Failed)
        assertThat(threadsListContent(hasThreads = false, hasFailedToLoad = false, status = end)).isEqualTo(ThreadsListContent.Empty)
        assertThat(threadsListContent(hasThreads = false, hasFailedToLoad = false, status = more)).isEqualTo(ThreadsListContent.Loading)
        assertThat(threadsListContent(hasThreads = false, hasFailedToLoad = false, status = loading)).isEqualTo(ThreadsListContent.Loading)
    }

    @Test
    fun `the page reads its first page itself and shows placeholders until it comes`() = runTest {
        var reads = 0
        val answer = CompletableDeferred<Result<Unit>>()
        val service = FakeThreadsListService(paginationStatus = MutableStateFlow(more), paginate = {
            reads++
            answer.await()
        })
        createPresenter(service).test {
            val first = awaitItem()
            assertThat(first.content).isEqualTo(ThreadsListContent.Loading)
            // One read at a time, however often the page is drawn or asks
            first.eventSink(ThreadsListEvent.Paginate)
            consumeItemsUntilTimeout()
            assertThat(reads).isEqualTo(1)
            answer.complete(Result.success(Unit))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a room without threads is the empty page`() = runTest {
        val status = MutableStateFlow<ThreadListPaginationStatus>(more)
        val service = FakeThreadsListService(paginationStatus = status, paginate = {
            status.value = end
            Result.success(Unit)
        })
        createPresenter(service).test {
            assertThat(consumeItemsUntilPredicate { it.content != ThreadsListContent.Loading }.last().content).isEqualTo(ThreadsListContent.Empty)
        }
    }

    @Test
    fun `rows that come after the end of the list never show the empty page`() = runTest {
        // The state reaches the page before the rows, which take two hops: an end with no row yet is not «no threads»
        val service = FakeThreadsListService(
            paginationStatus = MutableStateFlow(end),
            subscribeToItemUpdates = {
                flow {
                    emit(emptyList())
                    delay(100.milliseconds)
                    emit(listOf(aThreadListItem()))
                }
            },
        )
        createPresenter(service).test {
            val states = consumeItemsUntilPredicate { it.threads.isNotEmpty() }
            assertThat(states.map { it.content }).doesNotContain(ThreadsListContent.Empty)
            assertThat(states.last().content).isEqualTo(ThreadsListContent.List)
        }
    }

    @Test
    fun `a failed first read shows the error, and the idle state after it reads nothing by itself`() = runTest {
        val status = MutableStateFlow<ThreadListPaginationStatus>(more)
        val paginate = lambdaRecorder<Result<Unit>> {
            status.value = loading
            status.value = more
            Result.failure(IllegalStateException("offline"))
        }
        createPresenter(FakeThreadsListService(paginationStatus = status, paginate = paginate)).test {
            val failed = consumeItemsUntilPredicate { it.content != ThreadsListContent.Loading }.last()
            assertThat(failed.content).isEqualTo(ThreadsListContent.Failed)
            assertThat(failed.hasFailedToLoad).isTrue()
            // Scrolling asks for more: nothing is read until Retry
            failed.eventSink(ThreadsListEvent.Paginate)
            paginate.assertions().isCalledOnce()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Retry reads again`() = runTest {
        val status = MutableStateFlow<ThreadListPaginationStatus>(more)
        var fails = true
        val paginate = lambdaRecorder<Result<Unit>> {
            if (fails) {
                Result.failure(IllegalStateException("offline"))
            } else {
                status.value = end
                Result.success(Unit)
            }
        }
        createPresenter(FakeThreadsListService(paginationStatus = status, paginate = paginate)).test {
            val failed = consumeItemsUntilPredicate { it.content == ThreadsListContent.Failed }.last()
            fails = false
            failed.eventSink(ThreadsListEvent.Retry)
            assertThat(consumeItemsUntilPredicate { it.content == ThreadsListContent.Empty }.last().hasFailedToLoad).isFalse()
            paginate.assertions().isCalledExactly(2)
        }
    }

    @Test
    fun `older threads that fail to load keep the rows and offer Retry under them`() = runTest {
        val status = MutableStateFlow<ThreadListPaginationStatus>(more)
        val items = MutableStateFlow<List<ThreadListItem>>(listOf(aThreadListItem()))
        val paginate = lambdaRecorder<Result<Unit>> { Result.failure(IllegalStateException("offline")) }
        createPresenter(FakeThreadsListService(items = items, paginationStatus = status, paginate = paginate)).test {
            val rows = consumeItemsUntilPredicate { it.threads.isNotEmpty() }.last()
            assertThat(rows.content).isEqualTo(ThreadsListContent.List)
            // A page with rows reads more only when asked
            paginate.assertions().isNeverCalled()
            rows.eventSink(ThreadsListEvent.Paginate)
            val failed = consumeItemsUntilPredicate { it.hasFailedToLoad }.last()
            assertThat(failed.content).isEqualTo(ThreadsListContent.List)
            assertThat(failed.threads).hasSize(1)
            failed.eventSink(ThreadsListEvent.Paginate)
            paginate.assertions().isCalledOnce()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the end of the list reads no more`() = runTest {
        val paginate = lambdaRecorder<Result<Unit>> { Result.success(Unit) }
        val service = FakeThreadsListService(
            items = MutableStateFlow(listOf(aThreadListItem())),
            paginationStatus = MutableStateFlow(end),
            paginate = paginate,
        )
        createPresenter(service).test {
            consumeItemsUntilPredicate { it.threads.isNotEmpty() }.last().eventSink(ThreadsListEvent.Paginate)
            paginate.assertions().isNeverCalled()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun createPresenter(service: FakeThreadsListService) = ThreadsListPresenter(
        room = FakeJoinedRoom(threadsListService = service),
        timelineItemContentFactory = aTimelineItemContentFactory(),
        messageSummaryFormatter = FakeMessageSummaryFormatter(),
        dateFormatter = FakeDateFormatter(),
    )
}
