/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.aTimelineItemsFactory
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactory
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactoryConfig
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemDaySeparatorModel
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.TimelineItemDebugInfo
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.Receipt
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemDebugInfoProvider
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.matrix.api.timeline.item.virtual.VirtualTimelineItem
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The «Not translated» line through the real items factory (docs/DESIGNS/skipped-translation-marker.md § 5, amendments 3–6). */
class NotTranslatedRowsTest {
    private val me = A_USER_ID
    private val bob = UserId("@bob:server.org")
    private val agent = UserId("@assistant-alice:server.org")
    private val otherAgent = UserId("@agent-carol:server.org")

    @Test
    fun `a marker has no row, and its message gets the line once the agent is known to be joined`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0), marker(1)))
        assertThat(eventIds(factory)).containsExactly("e0")
        assertThat(notTranslated(factory)).isEmpty()
        factory.setJoinedMembers(setOf(me.value, bob.value, agent.value))
        assertThat(notTranslated(factory)).containsExactly("e0")
        assertThat(factory.hasSkipMarkers.value).isTrue()
    }

    @Test
    fun `two agents' markers give one line, and an agent who isn't joined draws none`() = runTest {
        val factory = factory()
        factory.setJoinedMembers(setOf(agent.value, otherAgent.value))
        factory.replaceWith(listOf(message(0), marker(1), marker(2, sender = otherAgent), marker(3)))
        assertThat(eventIds(factory)).containsExactly("e0")
        assertThat(notTranslated(factory)).containsExactly("e0")
        factory.setJoinedMembers(setOf(bob.value))
        assertThat(notTranslated(factory)).isEmpty()
    }

    @Test
    fun `no line where another agent's translation answers the message`() = runTest {
        val factory = factory()
        factory.setJoinedMembers(setOf(agent.value, otherAgent.value))
        factory.replaceWith(listOf(message(0), marker(1)))
        assertThat(notTranslated(factory)).containsExactly("e0")
        factory.replaceWith(listOf(message(0), marker(1), translation(2, sender = otherAgent)))
        assertThat(notTranslated(factory)).isEmpty()
    }

    @Test
    fun `a forged marker from a person, and a marker under a removed message, draw nothing`() = runTest {
        val factory = factory()
        factory.setJoinedMembers(setOf(agent.value, bob.value))
        factory.replaceWith(listOf(message(0), marker(1, sender = bob)))
        assertThat(notTranslated(factory)).isEmpty()
        factory.replaceWith(listOf(event(0, RedactedContent(threadInfo = null), sender = bob), marker(1)))
        assertThat(notTranslated(factory)).isEmpty()
    }

    @Test
    fun `a marker redacted while the room is open stays without a row`() = runTest {
        val factory = factory()
        factory.setJoinedMembers(setOf(agent.value))
        factory.replaceWith(listOf(message(0), marker(1)))
        assertThat(eventIds(factory)).containsExactly("e0")
        // The SDK redacts the item in place and drops its JSON
        factory.replaceWith(listOf(message(0), event(1, RedactedContent(threadInfo = null), sender = agent)))
        assertThat(eventIds(factory)).containsExactly("e0")
        assertThat(notTranslated(factory)).isEmpty()
    }

    @Test
    fun `an agent's reply this device can't decrypt yet counts as an answer`() = runTest {
        val factory = factory()
        factory.setJoinedMembers(setOf(agent.value, otherAgent.value))
        val undecryptable = event(
            2,
            UnableToDecryptContent(UnableToDecryptContent.Data.Unknown, threadInfo = null),
            sender = otherAgent,
            json = """{"type":"m.room.encrypted","sender":"${otherAgent.value}","content":{"algorithm":"m.megolm.v1.aes-sha2",
                |"ciphertext":"x","m.relates_to":{"m.in_reply_to":{"event_id":"${'$'}e0"}}}}""".trimMargin(),
        )
        factory.replaceWith(listOf(message(0), marker(1), undecryptable))
        assertThat(notTranslated(factory)).isEmpty()
    }

    @Test
    fun `a reader's receipt on a hidden marker reads the message before it`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0, sender = me, isOwn = true), marker(1, receipts = listOf(bob))))
        assertThat(factory.readProgress.value.readersOf("\$e0").map { it.userId }).containsExactly(bob.value)
        assertThat(factory.readProgress.value.isRead("\$e0")).isTrue()
    }

    @Test
    fun `a hidden marker doesn't split its neighbours' group`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0), marker(1), message(2)))
        assertThat(eventIds(factory)).containsExactly("e0", "e2")
        assertThat(positions(factory)).containsExactly(TimelineItemGroupPosition.First, TimelineItemGroupPosition.Last).inOrder()
    }

    @Test
    fun `a day divider with only a hidden marker under it is not drawn`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(divider(0), message(0), divider(1), marker(1)))
        assertThat(daySeparators(factory)).isEqualTo(1)
        factory.replaceWith(listOf(divider(0), message(0), divider(1), marker(1), message(2)))
        assertThat(daySeparators(factory)).isEqualTo(2)
    }

    private fun TestScope.factory(): TimelineItemsFactory = aTimelineItemsFactory(
        config = TimelineItemsFactoryConfig(computeReadReceipts = false, computeReactions = false),
    )

    private fun message(index: Int, sender: UserId = bob, isOwn: Boolean = false) =
        event(index, aMessageContent("Hello $index"), sender = sender, isOwn = isOwn)

    private fun marker(index: Int, sender: UserId = agent, receipts: List<UserId> = emptyList()) = event(
        index,
        UnknownContent,
        sender = sender,
        receipts = receipts,
        json = """{"type":"com.spiral.tool.skipped","sender":"${sender.value}","event_id":"${'$'}e$index","content":{
            |"m.relates_to":{"rel_type":"m.reference","event_id":"${'$'}e0"},
            |"com.spiral.tool.skipped":{"kinds":["translate"]}}}""".trimMargin(),
    )

    private fun translation(index: Int, sender: UserId) = event(
        index,
        aMessageContent("Hallo", inReplyTo = InReplyTo.NotLoaded(EventId("\$e0"))),
        sender = sender,
        json = """{"type":"m.room.message","sender":"${sender.value}","content":{"msgtype":"m.text","body":"Hallo",
            |"com.matrixagent.automation_output":"v=1","m.relates_to":{"m.in_reply_to":{"event_id":"${'$'}e0"}}}}""".trimMargin(),
    )

    private fun divider(day: Int) = MatrixTimelineItem.Virtual(UniqueId("d$day"), VirtualTimelineItem.DayDivider(day * DAY))

    private fun event(
        index: Int,
        content: EventContent,
        sender: UserId,
        isOwn: Boolean = false,
        receipts: List<UserId> = emptyList(),
        json: String? = null,
    ) = MatrixTimelineItem.Event(
        uniqueId = UniqueId("e$index"),
        event = anEventTimelineItem(
            eventId = EventId("\$e$index"),
            sender = sender,
            isOwn = isOwn,
            timestamp = index * 1000L,
            content = content,
            receipts = receipts.map { Receipt(it, timestamp = 0) }.let { persistentListOf(*it.toTypedArray()) },
            debugInfoProvider = TimelineItemDebugInfoProvider { TimelineItemDebugInfo(model = "", originalJson = json, latestEditedJson = null) },
        ),
    )

    /** Oldest first. */
    private suspend fun rows(factory: TimelineItemsFactory): List<TimelineItem.Event> = factory.timelineItems.first().flatMap { row ->
        when (row) {
            is TimelineItem.Event -> listOf(row)
            is TimelineItem.GroupedEvents -> row.events.reversed()
            is TimelineItem.Virtual -> emptyList()
        }
    }.reversed()

    private suspend fun eventIds(factory: TimelineItemsFactory) = rows(factory).map { it.id.value }

    private suspend fun notTranslated(factory: TimelineItemsFactory) = rows(factory).filter { it.notTranslated }.map { it.id.value }

    private suspend fun positions(factory: TimelineItemsFactory) = rows(factory).map { it.groupPosition }

    private suspend fun daySeparators(factory: TimelineItemsFactory) =
        factory.timelineItems.first().count { it is TimelineItem.Virtual && it.model is TimelineItemDaySeparatorModel }

    private companion object {
        const val DAY = 86_400_000L
    }
}
