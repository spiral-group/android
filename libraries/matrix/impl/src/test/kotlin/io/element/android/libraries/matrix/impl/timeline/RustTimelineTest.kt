/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */
@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.matrix.impl.timeline

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.virtual.VirtualTimelineItem
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustEventTimelineItem
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoomListService
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiTimeline
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiTimelineItem
import io.element.android.libraries.matrix.impl.room.RoomContentForwarder
import io.element.android.libraries.matrix.impl.timeline.item.event.StableEventProviders
import io.element.android.libraries.matrix.impl.timeline.item.event.rustEventProviders
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.services.toolbox.api.systemclock.SystemClock
import io.element.android.services.toolbox.test.systemclock.A_FAKE_TIMESTAMP
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.LazyTimelineItemProvider
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.SpiralDirectSendException as RustSpiralDirectSendException
import org.matrix.rustcomponents.sdk.Timeline as InnerTimeline

class RustTimelineTest {
    @Test
    fun `ensure that the timeline emits new loading item when pagination does not bring new events`() = runTest {
        val inner = FakeFfiTimeline()
        val paginationResult = CompletableDeferred<Boolean>()
        inner.paginateBackwardsResult = { paginationResult.await() }
        val systemClock = FakeSystemClock()
        val sut = createRustTimeline(
            inner = inner,
            systemClock = systemClock,
        )
        sut.timelineItems.test {
            // Give time for the listener to be set
            runCurrent()
            inner.emitDiff(
                listOf(
                    TimelineDiff.Reset(emptyList())
                )
            )
            with(awaitItem()) {
                assertThat(size).isEqualTo(2)
                // The loading
                assertThat((get(0) as MatrixTimelineItem.Virtual).virtual).isEqualTo(
                    VirtualTimelineItem.LoadingIndicator(
                        direction = Timeline.PaginationDirection.BACKWARDS,
                        timestamp = A_FAKE_TIMESTAMP,
                    )
                )
                // Typing notification
                assertThat((get(1) as MatrixTimelineItem.Virtual).virtual).isEqualTo(VirtualTimelineItem.TypingNotification)
            }
            systemClock.epochMillisResult = A_FAKE_TIMESTAMP + 1
            // Start pagination
            backgroundScope.launch { sut.paginate(Timeline.PaginationDirection.BACKWARDS) }
            runCurrent()
            // No new events received, finish the pagination with more events to load
            paginationResult.complete(false)
            // expect an item to be emitted, with an updated timestamp
            with(awaitItem()) {
                assertThat(size).isEqualTo(2)
                // The loading
                assertThat((get(0) as MatrixTimelineItem.Virtual).virtual).isEqualTo(
                    VirtualTimelineItem.LoadingIndicator(
                        direction = Timeline.PaginationDirection.BACKWARDS,
                        timestamp = A_FAKE_TIMESTAMP + 1,
                    )
                )
                // Typing notification
                assertThat((get(1) as MatrixTimelineItem.Virtual).virtual).isEqualTo(VirtualTimelineItem.TypingNotification)
            }
        }
    }

    // AGENT-PLATFORM: the events' providers live as long as the timeline (A15 § 10.2)
    @Test
    fun `closing the timeline lets go of its events' providers`() = runTest {
        val inner = FakeFfiTimeline()
        val eventProviders = rustEventProviders()
        // A scope of its own, which closing cancels
        val sut = createRustTimeline(inner = inner, coroutineScope = CoroutineScope(backgroundScope.coroutineContext + Job()), eventProviders = eventProviders)
        sut.timelineItems.test {
            runCurrent()
            inner.emitDiff(listOf(TimelineDiff.Reset(listOf(FakeFfiTimelineItem(asEventResult = aRustEventTimelineItem())))))
            awaitItem()
            assertThat(eventProviders.size).isEqualTo(1)
            sut.close()
            assertThat(eventProviders.size).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }
    @Test
    fun `ensure that starting a pagination does not emit a new loading item`() = runTest {
        val inner = FakeFfiTimeline()
        val paginationResult = CompletableDeferred<Boolean>()
        inner.paginateForwardsResult = { paginationResult.await() }
        val systemClock = FakeSystemClock()
        val sut = createRustTimeline(
            inner = inner,
            mode = Timeline.Mode.FocusedOnEvent(AN_EVENT_ID),
            systemClock = systemClock,
        )
        sut.timelineItems.test {
            // Give time for the listener to be set
            runCurrent()
            inner.emitDiff(listOf(TimelineDiff.Reset(listOf(FakeFfiTimelineItem()))))
            assertThat(awaitItem().forwardLoadingIndicatorTimestamp()).isEqualTo(A_FAKE_TIMESTAMP)
            systemClock.epochMillisResult = A_FAKE_TIMESTAMP + 1
            // Start pagination: a loading item with a new timestamp would trigger another pagination, which would be rejected
            backgroundScope.launch { sut.paginate(Timeline.PaginationDirection.FORWARDS) }
            runCurrent()
            assertThat(sut.forwardPaginationStatus.value.isPaginating).isTrue()
            expectNoEvents()
            // Finish pagination without new events: a loading item with a new timestamp is emitted, to paginate again
            paginationResult.complete(false)
            assertThat(awaitItem().forwardLoadingIndicatorTimestamp()).isEqualTo(A_FAKE_TIMESTAMP + 1)
        }
    }

    // AGENT-PLATFORM (1.0.5): a vote and an end go out directly, never through the room's send queue
    @Test
    fun `a poll's vote goes out directly, and a refusal comes back as its kind without the SDK's text`() = runTest {
        val inner = FakeFfiTimeline()
        val votes = mutableListOf<Pair<String, List<String>>>()
        var refusal: Throwable? = null
        inner.spiralSendPollResponseLambda = { poll, answers -> refusal?.let { throw it } ?: votes.add(poll to answers) }
        val sut = createRustTimeline(inner)

        assertThat(sut.sendPollResponse(EventId("\$poll"), listOf("a", "b")).isSuccess).isTrue()
        assertThat(votes).containsExactly("\$poll" to listOf("a", "b"))

        refusal = RustSpiralDirectSendException.IdentityViolations(listOf("@bob:server.org"))
        assertThat(sut.sendPollResponse(EventId("\$poll"), listOf("a")).exceptionOrNull())
            .isInstanceOf(SpiralDirectSendException.IdentityViolations::class.java)
        refusal = RustSpiralDirectSendException.Transient("timed out talking to @bob:server.org")
        val transient = sut.sendPollResponse(EventId("\$poll"), listOf("a")).exceptionOrNull()
        assertThat(transient).isInstanceOf(SpiralDirectSendException.Transient::class.java)
        assertThat(transient!!.message).doesNotContain("@bob")
    }

    @Test
    fun `a poll's end goes out directly, and a refusal comes back as its kind`() = runTest {
        val inner = FakeFfiTimeline()
        val ends = mutableListOf<String>()
        var refusal: Throwable? = null
        inner.spiralEndPollLambda = { poll, _ -> refusal?.let { throw it } ?: ends.add(poll) }
        val sut = createRustTimeline(inner)

        assertThat(sut.endPoll(EventId("\$poll"), "ended").isSuccess).isTrue()
        assertThat(ends).containsExactly("\$poll")

        refusal = RustSpiralDirectSendException.CrossVerificationRequired()
        assertThat(sut.endPoll(EventId("\$poll"), "ended").exceptionOrNull())
            .isInstanceOf(SpiralDirectSendException.CrossVerificationRequired::class.java)
        refusal = IllegalStateException("panic")
        assertThat(sut.endPoll(EventId("\$poll"), "ended").exceptionOrNull()).isInstanceOf(SpiralDirectSendException.Failed::class.java)
    }
}

private fun List<MatrixTimelineItem>.forwardLoadingIndicatorTimestamp(): Long? {
    return filterIsInstance<MatrixTimelineItem.Virtual>()
        .map { it.virtual }
        .filterIsInstance<VirtualTimelineItem.LoadingIndicator>()
        .singleOrNull { it.direction == Timeline.PaginationDirection.FORWARDS }
        ?.timestamp
}

private fun TestScope.createRustTimeline(
    inner: InnerTimeline,
    mode: Timeline.Mode = Timeline.Mode.Live,
    systemClock: SystemClock = FakeSystemClock(),
    joinedRoom: JoinedRoom = FakeJoinedRoom().apply { givenRoomInfo(aRoomInfo()) },
    coroutineScope: CoroutineScope = backgroundScope,
    dispatcher: CoroutineDispatcher = testCoroutineDispatchers().io,
    roomContentForwarder: RoomContentForwarder = RoomContentForwarder(FakeFfiRoomListService()),
    eventProviders: StableEventProviders<LazyTimelineItemProvider> = rustEventProviders(), // AGENT-PLATFORM
): RustTimeline {
    return RustTimeline(
        inner = inner,
        mode = mode,
        systemClock = systemClock,
        joinedRoom = joinedRoom,
        coroutineScope = coroutineScope,
        dispatcher = dispatcher,
        roomContentForwarder = roomContentForwarder,
        eventProviders = eventProviders, // AGENT-PLATFORM
    )
}
