/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.aTimelineItemsFactory
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactoryConfig
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.Receipt
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.spiral.timeline.ReadProgressState
import io.element.android.libraries.spiral.timeline.Reader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The ticks and Seen by of the room's live timeline (W3 § 4, A15 § 8.4). */
class SpiralReadProgressTest {
    @Test
    fun `a reader's receipt reads every own message before it, from the events and not the rows`() = runTest {
        val factory = aTimelineItemsFactory(TimelineItemsFactoryConfig(computeReadReceipts = false, computeReactions = false))
        factory.replaceWith(
            listOf(
                own(1),
                own(2),
                // Someone else's event with no row of its own carries the receipt
                MatrixTimelineItem.Event(UniqueId("3"), anEventTimelineItem(eventId = EventId("$3"), receipts = persistentListOf(Receipt(BOB, 30)))),
                own(4),
            )
        )
        val state = factory.readProgress.value
        assertThat(listOf("$1", "$2", "$4").filter(state::isRead)).containsExactly("$1", "$2")
        assertThat(factory.seenBy(EventId("$2")).map { it.userId }).containsExactly(BOB)
        assertThat(factory.seenBy(EventId("$4"))).isEmpty()
    }

    @Test
    fun `an edit or a removal in flight is not on the server, and shows the ring`() = runTest {
        val factory = aTimelineItemsFactory(TimelineItemsFactoryConfig(computeReadReceipts = false, computeReactions = false))
        factory.replaceWith(
            listOf(
                own(1, edit = LocalEventSendState.Sending.Event),
                MatrixTimelineItem.Event(UniqueId("2"), anEventTimelineItem(eventId = EventId("$2"), receipts = persistentListOf(Receipt(BOB, 30)))),
            )
        )
        assertThat(factory.readProgress.value.isRead("$1")).isFalse()
        val progress = SpiralReadProgress(factory.readProgress.value, isShown = true, seenBy = factory::seenBy)
        val editing = aTimelineItemEvent(eventId = EventId("$1"), isMine = true, editSendState = LocalEventSendState.Sending.Event)
        assertThat(editing.deliveryStatus(progress)).isEqualTo(DeliveryStatus.Sending)
    }

    @Test
    fun `statuses - ring, one tick, two ticks, nothing for a failure or someone else`() {
        val read = readProgressStateOf("$2")
        val shown = SpiralReadProgress(read, isShown = true, seenBy = { persistentListOf() })
        assertThat(aTimelineItemEvent(eventId = EventId("$1"), isMine = true).deliveryStatus(shown)).isEqualTo(DeliveryStatus.Sent)
        assertThat(aTimelineItemEvent(eventId = EventId("$2"), isMine = true).deliveryStatus(shown)).isEqualTo(DeliveryStatus.Read)
        assertThat(aTimelineItemEvent(isMine = true).copy(eventId = null).deliveryStatus(shown)).isEqualTo(DeliveryStatus.Sending)
        assertThat(
            aTimelineItemEvent(
                eventId = EventId("$2"),
                isMine = true,
                sendState = LocalEventSendState.Failed.Unknown("x", isRecoverable = false),
            ).deliveryStatus(shown)
        ).isNull()
        assertThat(aTimelineItemEvent(eventId = EventId("$2")).deliveryStatus(shown)).isNull()
        // Share presence off: one tick, never two
        val hidden = SpiralReadProgress(read, isShown = false, seenBy = { persistentListOf() })
        assertThat(aTimelineItemEvent(eventId = EventId("$2"), isMine = true).deliveryStatus(hidden)).isEqualTo(DeliveryStatus.Sent)
    }

    @Test
    fun `in a thread or a focused timeline a sent own message has one tick, never two`() {
        assertThat(aTimelineItemEvent(eventId = EventId("$1"), isMine = true).deliveryStatus(null)).isEqualTo(DeliveryStatus.Sent)
        assertThat(aTimelineItemEvent(eventId = EventId("$1"), isMine = true, sendState = LocalEventSendState.Sending.Event).deliveryStatus(null))
            .isEqualTo(DeliveryStatus.Sending)
        assertThat(aTimelineItemEvent(eventId = EventId("$1")).deliveryStatus(null)).isNull()
    }

    @Test
    fun `Seen by is offered for any message someone reached, with Share presence on`() {
        val read = ReadProgressState(readersByEvent = mapOf("$2" to listOf(Reader(BOB.value, 30))), readOwnMessages = setOf("$2"))
        val shown = SpiralReadProgress(read, isShown = true, seenBy = { persistentListOf() })
        val hidden = SpiralReadProgress(read, isShown = false, seenBy = { persistentListOf() })
        assertThat(aTimelineItemEvent(eventId = EventId("$2"), isMine = true).hasReaders(shown)).isTrue()
        assertThat(aTimelineItemEvent(eventId = EventId("$2")).hasReaders(shown)).isTrue()
        // Share presence off, nobody there yet, no progress
        assertThat(aTimelineItemEvent(eventId = EventId("$2"), isMine = true).hasReaders(hidden)).isFalse()
        assertThat(aTimelineItemEvent(eventId = EventId("$9"), isMine = true).hasReaders(shown)).isFalse()
        assertThat(aTimelineItemEvent(eventId = EventId("$2"), isMine = true).hasReaders(null)).isFalse()
    }

    private fun own(n: Int, edit: LocalEventSendState? = null) = MatrixTimelineItem.Event(
        UniqueId("$n"),
        anEventTimelineItem(eventId = EventId("$$n"), isOwn = true, sender = A_USER_ID, editSendState = edit, content = aMessageContent()),
    )

    /** A state where the given own messages are read. */
    private fun readProgressStateOf(vararg read: String) = ReadProgressState(readersByEvent = emptyMap(), readOwnMessages = read.toSet())

    private companion object {
        val BOB = UserId("@bob:server")
    }
}
