/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.threads

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.aTimelineItemContentFactory
import io.element.android.features.messages.impl.messagesummary.FakeMessageSummaryFormatter
import io.element.android.features.messages.impl.threads.list.ThreadsListEvent
import io.element.android.features.messages.impl.threads.list.ThreadsListPresenter
import io.element.android.features.messages.impl.threads.list.aThreadListItem
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.room.threads.ThreadListItem
import io.element.android.libraries.matrix.test.AN_AVATAR_URL
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_NAME
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.threads.FakeThreadsListService
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ThreadsListPresenterTest {
    @Test
    fun `present - initial state`() = runTest {
        createThreadsListPresenter().test {
            awaitItem().run {
                assertThat(threads).isEmpty()
                assertThat(roomId).isEqualTo(A_ROOM_ID)
                assertThat(roomName).isEqualTo(A_ROOM_NAME)
                assertThat(roomAvatarUrl).isEqualTo(AN_AVATAR_URL)
            }
            // AGENT-PLATFORM: the empty page reads its first pages itself (decision 357): the reads' own states follow
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - paginate`() = runTest {
        // AGENT-PLATFORM: an empty page reads by itself until it has a row (decision 357), so the first read brings one
        val items = MutableStateFlow<List<ThreadListItem>>(emptyList())
        val paginateRecorder = lambdaRecorder<Result<Unit>> {
            items.value = listOf(aThreadListItem())
            Result.success(Unit)
        }
        val threadsListService = FakeThreadsListService(items = items, paginate = paginateRecorder)
        val room = FakeJoinedRoom(threadsListService = threadsListService)
        createThreadsListPresenter(room).test {
            // Pagination is automatically triggered on start, so we should have one call to paginate already
            val withRows = consumeItemsUntilPredicate { it.threads.isNotEmpty() }.last()
            paginateRecorder.assertions().isCalledOnce()

            withRows.eventSink(ThreadsListEvent.Paginate) // AGENT-PLATFORM

            // We should have a second call to paginate after the event is sent
            paginateRecorder.assertions().isCalledExactly(2)
            cancelAndIgnoreRemainingEvents() // AGENT-PLATFORM
        }
    }

    private fun createThreadsListPresenter(
        room: FakeJoinedRoom = FakeJoinedRoom(),
    ): ThreadsListPresenter {
        return ThreadsListPresenter(
            room = room,
            timelineItemContentFactory = aTimelineItemContentFactory(),
            messageSummaryFormatter = FakeMessageSummaryFormatter(),
            dateFormatter = FakeDateFormatter(),
        )
    }
}
