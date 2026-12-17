/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.SdkMapping
import io.element.android.features.messages.impl.fixtures.aTimelineItemsFactory
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.TimelineState
import io.element.android.features.messages.impl.timeline.TimelineView
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineItemReactions
import io.element.android.features.messages.impl.timeline.aTimelineState
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactoryConfig
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState
import io.element.android.features.messages.impl.typing.aTypingNotificationState
import io.element.android.features.messages.impl.typing.aTypingRoomMember
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShield
import io.element.android.libraries.matrix.api.timeline.item.event.Receipt
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.spiral.timeline.ReadProgressState
import io.element.android.libraries.spiral.timeline.Reader
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * A15 § 10.2, gate G7: what a receipt, a typing change, a new message, a reaction or a hidden event recomposes in the timeline. The
 * screen hands the timeline new callbacks and a new event sink with every state, as `MessagesView` and the presenter do, so the rows must
 * not depend on them.
 */
@Config(qualifiers = "h1024dp") // every row on screen
class RowStabilityTest : RobolectricTest() {
    // Newest first, as the timeline lists them
    private val items = persistentListOf<TimelineItem>(
        ownMessage(4),
        incomingMessage(2),
        ownMessage(3),
        incomingMessage(1),
        ownMessage(2),
        ownMessage(1),
    )
    private val allRows = items.map { (it as TimelineItem.Event).eventId!!.value }

    @Test
    fun `a receipt that moves recomposes no row, and only the send info whose ticks change`() = runAndroidComposeUiTest {
        val probe = CountingProbe()
        val holder = mutableStateOf(aTimelineState(timelineItems = items, readProgress = readUpTo(1), eventSink = EventsRecorder<TimelineEvent>()))
        setTimeline(holder, probe)
        assertThat(probe.rows.toSet()).containsExactlyElementsIn(allRows)

        probe.clear()
        holder.value = holder.value.copy(readProgress = readUpTo(2), eventSink = newEventSink())
        waitForIdle()

        assertThat(probe.rows).isEmpty()
        assertThat(probe.sendInfos).containsExactly(own(2))
    }

    @Test
    fun `a receipt that changes no tick recomposes nothing`() = runAndroidComposeUiTest {
        val probe = CountingProbe()
        val holder = mutableStateOf(aTimelineState(timelineItems = items, readProgress = readUpTo(2), eventSink = EventsRecorder<TimelineEvent>()))
        setTimeline(holder, probe)

        probe.clear()
        // Someone else reads the same messages: a new progress, the same ticks
        holder.value = holder.value.copy(readProgress = readUpTo(2, reader = "@carol:server"), eventSink = newEventSink())
        waitForIdle()

        assertThat(probe.rows).isEmpty()
        assertThat(probe.sendInfos).isEmpty()
    }

    @Test
    fun `a typing start and stop recompose no row`() = runAndroidComposeUiTest {
        val probe = CountingProbe()
        val holder = mutableStateOf(aTimelineState(timelineItems = items, readProgress = readUpTo(1), eventSink = EventsRecorder<TimelineEvent>()))
        setTimeline(holder, probe)

        probe.clear()
        holder.value = holder.value.copy(
            typingNotificationState = aTypingNotificationState(typingMembers = listOf(aTypingRoomMember())),
            eventSink = newEventSink(),
        )
        waitForIdle()
        holder.value = holder.value.copy(typingNotificationState = aTypingNotificationState(), eventSink = newEventSink())
        waitForIdle()

        assertThat(probe.rows).isEmpty()
        assertThat(probe.sendInfos).isEmpty()
    }

    @Test
    fun `a new message composes its row and recomposes at most the one it follows`() = runAndroidComposeUiTest {
        val probe = CountingProbe()
        val holder = mutableStateOf(aTimelineState(timelineItems = items, readProgress = readUpTo(1), eventSink = EventsRecorder<TimelineEvent>()))
        setTimeline(holder, probe)

        probe.clear()
        holder.value = holder.value.copy(timelineItems = (listOf(ownMessage(5)) + items).toImmutableList(), eventSink = newEventSink())
        waitForIdle()

        // The new row, and own 4, which stops being the last outgoing message
        assertThat(probe.rows.size).isAtMost(2)
        assertThat(own(5) in probe.rows).isTrue()
        assertThat(probe.rows.toSet() - setOf(own(5), own(4))).isEmpty()
    }

    @Test
    fun `a reaction recomposes its row only`() = runAndroidComposeUiTest {
        val probe = CountingProbe()
        val holder = mutableStateOf(aTimelineState(timelineItems = items, readProgress = readUpTo(1), eventSink = EventsRecorder<TimelineEvent>()))
        setTimeline(holder, probe)

        probe.clear()
        val reacted = items.map { item ->
            if (item is TimelineItem.Event && item.eventId?.value == own(2)) item.copy(reactionsState = aTimelineItemReactions(count = 2)) else item
        }
        holder.value = holder.value.copy(timelineItems = reacted.toImmutableList(), eventSink = newEventSink())
        waitForIdle()

        assertThat(probe.rows).containsExactly(own(2))
    }

    @Test
    fun `a hidden event recomposes no row`() = runAndroidComposeUiTest {
        val probe = CountingProbe()
        val holder = mutableStateOf(aTimelineState(timelineItems = items, readProgress = readUpTo(1), eventSink = EventsRecorder<TimelineEvent>()))
        setTimeline(holder, probe)

        probe.clear()
        // An event the timeline doesn't show: a new list of the same items
        holder.value = holder.value.copy(timelineItems = items.toList().toImmutableList(), eventSink = newEventSink())
        waitForIdle()

        assertThat(probe.rows).isEmpty()
        assertThat(probe.sendInfos).isEmpty()
    }

    @Test
    fun `rows the factory makes from events the SDK sends again recompose only for what they show`() {
        // As production feeds the timeline: each SDK update maps its events anew, and the real factory turns them into rows
        val sdk = SdkMapping()
        val first = (1..6).map { n -> sdk.map(UniqueId("u$n"), anEventTimelineItem(eventId = EventId("\$sdk$n"), content = aMessageContent("Message $n"))) }
        val receiptMoved = first.toMutableList().apply {
            this[1] = sdk.remap(this[1]) { copy(receipts = persistentListOf(Receipt(UserId("@bob:server"), 2))) }
            this[2] = sdk.remap(this[2])
        }
        val shieldChanged = receiptMoved.toMutableList().apply { this[3] = sdk.remap(this[3], shield = MessageShield.UnknownDevice(isCritical = true)) }
        val built = mutableListOf<ImmutableList<TimelineItem>>()
        runTest {
            val factory = aTimelineItemsFactory(TimelineItemsFactoryConfig(computeReadReceipts = false, computeReactions = true))
            for (items in listOf(first, receiptMoved, shieldChanged)) {
                factory.replaceWith(items)
                built += factory.timelineItems.first()
            }
        }

        runAndroidComposeUiTest {
            val probe = CountingProbe()
            val holder = mutableStateOf(aTimelineState(timelineItems = built[0], readProgress = readUpTo(1), eventSink = EventsRecorder<TimelineEvent>()))
            setTimeline(holder, probe)
            assertThat(probe.rows.toSet()).containsExactlyElementsIn((1..6).map { "\$sdk$it" })

            probe.clear()
            holder.value = holder.value.copy(timelineItems = built[1], eventSink = newEventSink())
            waitForIdle()
            assertThat(probe.rows).isEmpty()

            holder.value = holder.value.copy(timelineItems = built[2], eventSink = newEventSink())
            waitForIdle()
            assertThat(probe.rows).containsExactly("\$sdk4")
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setTimeline(holder: MutableState<TimelineState>, probe: CountingProbe) {
        val protection = aTimelineProtectionState()
        setSafeContent(clearAndroidUiDispatcher = true) {
            CompositionLocalProvider(LocalSpiralCompositionProbe provides probe) {
                val state = holder.value
                // Like MessagesView's: each new state brings new callbacks
                TimelineView(
                    state = state,
                    timelineProtectionState = protection,
                    onUserDataClick = { state.hashCode() },
                    onLinkClick = { state.hashCode() },
                    onContentClick = { state.hashCode() },
                    onGalleryItemClick = { _, _ -> state.hashCode() },
                    onMessageLongClick = { state.hashCode() },
                    onSwipeToReply = { state.hashCode() },
                    onReactionClick = { _, _ -> state.hashCode() },
                    onReactionLongClick = { _, _ -> state.hashCode() },
                    onMoreReactionsClick = { state.hashCode() },
                    onReadReceiptClick = { state.hashCode() },
                    onJoinCallClick = { state.hashCode() },
                )
            }
        }
    }

    private fun newEventSink(): (TimelineEvent) -> Unit {
        val recorder = EventsRecorder<TimelineEvent>()
        return { recorder(it) }
    }

    private class CountingProbe : SpiralCompositionProbe {
        val rows = mutableListOf<String>()
        val sendInfos = mutableListOf<String>()

        override fun onCompose(part: RowPart, rowId: String) {
            when (part) {
                RowPart.Row -> rows += rowId
                RowPart.SendInfo -> sendInfos += rowId
            }
        }

        fun clear() {
            rows.clear()
            sendInfos.clear()
        }
    }
}

private fun own(n: Int) = "\$own$n"

private fun ownMessage(n: Int) = aTimelineItemEvent(eventId = EventId(own(n)), isMine = true, content = aTimelineItemTextContent(body = "Own $n"))

private fun incomingMessage(n: Int) = aTimelineItemEvent(eventId = EventId("\$in$n"), content = aTimelineItemTextContent(body = "Incoming $n"))

/** Bob has read the own messages up to the [n]th, and every message before it. */
private fun readUpTo(n: Int, reader: String = "@bob:server"): SpiralReadProgress {
    val read = (1..n).map(::own)
    return SpiralReadProgress(
        state = ReadProgressState(
            readersByEvent = read.associateWith { listOf(Reader(reader, 0)) },
            readOwnMessages = read.toSet(),
        ),
        isShown = true,
        seenBy = { persistentListOf() },
    )
}
