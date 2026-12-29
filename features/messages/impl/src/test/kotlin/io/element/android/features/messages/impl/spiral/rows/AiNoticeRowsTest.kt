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
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.TimelineItemDebugInfo
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.Receipt
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemDebugInfoProvider
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** An assistant's reply that says it is AI, through the real items factory: the server asks, the app only draws. */
class AiNoticeRowsTest {
    private val agent = UserId("@assistant-alice:server.org")
    private var jsonReads = 0

    @Test
    fun `an assistant's reply the server marked says it is AI, and the one it didn't mark doesn't`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0), message(1, value = null), message(2, value = "false")))
        assertThat(noticed(factory)).containsExactly("e0")
    }

    @Test
    fun `the field means nothing from a person or from another server's agent`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0, sender = UserId("@bob:server.org")), message(1, sender = UserId("@assistant-eve:elsewhere.org"))))
        assertThat(noticed(factory)).isEmpty()
        assertThat(jsonReads).isEqualTo(0)
    }

    @Test
    fun `an edited reply keeps the line, and a removed one has none`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0, content = aMessageContent("Hello again", isEdited = true))))
        assertThat(noticed(factory)).containsExactly("e0")
        factory.replaceWith(listOf(message(0, content = RedactedContent(threadInfo = null))))
        assertThat(noticed(factory)).isEmpty()
    }

    @Test
    fun `a reply that decrypts late gets its line`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0, value = null, content = UnableToDecryptContent(UnableToDecryptContent.Data.Unknown, threadInfo = null))))
        assertThat(noticed(factory)).isEmpty()
        factory.replaceWith(listOf(message(0)))
        assertThat(noticed(factory)).containsExactly("e0")
    }

    @Test
    fun `the reply's words are the same with the line`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0)))
        val content = rows(factory).single().content as TimelineItemTextContent
        assertThat(content.body).isEqualTo("Hello")
        assertThat(content.plainText).isEqualTo("Hello")
    }

    @Test
    fun `a receipt that moves doesn't read the message's JSON again`() = runTest {
        val factory = factory()
        factory.replaceWith(listOf(message(0)))
        val reads = jsonReads
        factory.replaceWith(listOf(message(0, reader = UserId("@bob:server.org"))))
        assertThat(noticed(factory)).containsExactly("e0")
        assertThat(jsonReads).isEqualTo(reads)
    }

    private fun TestScope.factory(): TimelineItemsFactory = aTimelineItemsFactory(
        config = TimelineItemsFactoryConfig(computeReadReceipts = true, computeReactions = false),
    )

    private fun message(
        index: Int,
        sender: UserId = agent,
        value: String? = "true",
        content: EventContent = aMessageContent("Hello"),
        reader: UserId? = null,
    ) = MatrixTimelineItem.Event(
        uniqueId = UniqueId("e$index"),
        event = anEventTimelineItem(
            eventId = EventId("\$e$index"),
            sender = sender,
            timestamp = index * 1000L,
            content = content,
            receipts = if (reader == null) persistentListOf() else persistentListOf(Receipt(reader, timestamp = 1)),
            debugInfoProvider = TimelineItemDebugInfoProvider {
                jsonReads++
                val field = value?.let { ""","com.spiral.ai_notice":$it""" }.orEmpty()
                val json = """{"type":"m.room.message","sender":"${sender.value}","content":{"msgtype":"m.text","body":"Hello"$field}}"""
                TimelineItemDebugInfo(model = "", originalJson = json, latestEditedJson = null)
            },
        ),
    )

    private suspend fun rows(factory: TimelineItemsFactory) = factory.timelineItems.first().filterIsInstance<TimelineItem.Event>()

    private suspend fun noticed(factory: TimelineItemsFactory) =
        rows(factory).filter { (it.content as? TimelineItemTextContent)?.hasAiNotice == true }.map { it.id.value }
}
