/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.agents.test.FakeToolsTimelineEvent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The time the rules read of a plain event is the server's: an own event not yet echoed has none (the SDK's entry without a time). */
class ToolsTimelineReaderTest {
    private val rules = FakeRoomToolsRules()
    private val reader = ToolsTimelineReader(OWN, rules, FakeSpiralRoom())

    @Test
    fun `an own event sent but not yet echoed gives no time, and the echo gives the server's`() = runTest {
        // Sent: the server gave it an id, but the item is still the local echo, its time the phone's
        val sent = own(eventId = EventId("\$sent"), isRemote = false, localSendState = LocalEventSendState.Sent(EventId("\$sent")), ts = PHONE_TIME)
        assertThat(times(reader.read(listOf(sent)))).isEmpty()
        // The remote echo replaces it under the same item id, with the server's time
        val echoed = own(eventId = EventId("\$sent"), isRemote = true, localSendState = null, ts = SERVER_TIME)
        assertThat(times(reader.read(listOf(echoed)))).containsExactly(SERVER_TIME)
        assertThat(rules.timelineEvents.map { it.rawJson }).containsExactly("""{"origin_server_ts":$SERVER_TIME}""")
    }

    @Test
    fun `an own event still sending gives no time`() = runTest {
        val sending = own(eventId = null, isRemote = false, localSendState = LocalEventSendState.Sending.Event, ts = PHONE_TIME)
        assertThat(reader.read(listOf(sending))).isEmpty()
        assertThat(rules.timelineEvents).isEmpty()
    }

    private fun times(events: List<Any>) = events.map { (it as FakeToolsTimelineEvent).originServerTs }

    private fun own(eventId: EventId?, isRemote: Boolean, localSendState: LocalEventSendState?, ts: Long) = MatrixTimelineItem.Event(
        UniqueId("item-1"),
        anEventTimelineItem(
            sender = UserId(OWN),
            isOwn = true,
            isRemote = isRemote,
            localSendState = localSendState,
            timestamp = ts,
            content = aMessageContent(),
        ).copy(eventId = eventId),
    )

    private companion object {
        const val OWN = "@alice:matrix.org"
        const val PHONE_TIME = 9_000L
        const val SERVER_TIME = 5_000L
    }
}
