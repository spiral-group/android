/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.SdkMapping
import io.element.android.features.messages.impl.fixtures.aTimelineItemsFactory
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactory
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactoryConfig
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.test.timeline.FakeTextPillificator
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.TimelineItemDebugInfo
import io.element.android.libraries.matrix.api.timeline.item.event.EventReaction
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShield
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.ReactionSender
import io.element.android.libraries.matrix.api.timeline.item.event.Receipt
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemDebugInfoProvider
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/**
 * A15 § 10.2: what one SDK update costs a 500-row timeline through the real items factory. A content build is counted where a text
 * content is made (the pillificator); a row changed is one that is not the very instance it was, made again or copied, which Compose
 * would compare and may recompose. Events come as the SDK's mapper sends them ([SdkMapping]): new each time, with the event's same
 * providers. It bounds builds and copies, not allocations: every update still allocates the new list of rows and the passes' views of it.
 *
 * Typing has no scenario here: it never reaches the factory, whose only inputs are the SDK's items, the DM flag, the DM's other person
 * and a repass; TimelineState carries it, and RowStabilityTest shows it recomposes no row.
 */
class TimelineBuildCostTest {
    private val senders = listOf(UserId("@bob:server.org"), UserId("@carol:server.org"), UserId("@assistant-dan:server.org"))
    private val sdk = SdkMapping()
    private var contentBuilds = 0

    @Test
    fun `the first build makes every content once`() = runTest {
        val factory = factory()
        factory.replaceWith(timeline())
        assertThat(contentBuilds).isEqualTo(500)
        assertThat(rows(factory)).hasSize(500)
    }

    @Test
    fun `a new message builds one content and copies at most two rows`() = runTest {
        val factory = factory()
        val items = timeline()
        factory.replaceWith(items)
        val before = rows(factory)
        resetCounts()
        factory.replaceWith(items + message(500, senders[2]))
        assertThat(contentBuilds).isEqualTo(1)
        // The new row, and the decoration of it and of the bubble before it, whose group it joins
        assertThat(changed(before, rows(factory))).isAtMost(3)
        assertThat(unchanged(before, rows(factory))).isAtLeast(498)
    }

    @Test
    fun `a reaction builds no content and one row`() = runTest {
        val factory = factory(computeReactions = true)
        val items = timeline()
        factory.replaceWith(items)
        val before = rows(factory)
        resetCounts()
        // The last of its group, so that its reactions part it from nothing
        val index = 99
        val reaction = EventReaction("👍", persistentListOf(ReactionSender(senders[0], 1)))
        val reacted = sdk.remap(items[index]) { copy(reactions = persistentListOf(reaction)) }
        factory.replaceWith(items.toMutableList().apply { set(index, reacted) })
        assertThat(contentBuilds).isEqualTo(0)
        assertThat(changed(before, rows(factory))).isEqualTo(1)
        assertThat(unchanged(before, rows(factory))).isEqualTo(499)
    }

    @Test
    fun `a receipt that moves builds no content`() = runTest {
        val factory = factory(computeReadReceipts = true)
        val items = timeline().toMutableList()
        items[10] = sdk.remap(items[10]) { copy(receipts = persistentListOf(Receipt(senders[1], 1))) }
        factory.replaceWith(items.toList())
        val before = rows(factory)
        resetCounts()
        items[10] = sdk.remap(items[10]) { copy(receipts = persistentListOf()) }
        items[11] = sdk.remap(items[11]) { copy(receipts = persistentListOf(Receipt(senders[1], 2))) }
        factory.replaceWith(items.toList())
        assertThat(contentBuilds).isEqualTo(0)
        // The two rows that hold receipts, which they draw here: Seen by moves out of the rows with L3 (A15 § 8.4)
        assertThat(changed(before, rows(factory))).isEqualTo(2)
    }

    @Test
    fun `a receipt that moves, as the live timeline sees it, builds no content and changes no row`() = runTest {
        // The live timeline's config: Seen by and the ticks come from the read progress, not from the rows (W3 § 4)
        val factory = factory(computeReadReceipts = false)
        val items = timeline().toMutableList()
        items[10] = sdk.remap(items[10]) { copy(receipts = persistentListOf(Receipt(senders[1], 1))) }
        factory.replaceWith(items.toList())
        val before = rows(factory)
        resetCounts()
        // The SDK sends both events again, mapped anew, each with the receipts it now holds
        items[10] = sdk.remap(items[10]) { copy(receipts = persistentListOf()) }
        items[11] = sdk.remap(items[11]) { copy(receipts = persistentListOf(Receipt(senders[1], 2))) }
        factory.replaceWith(items.toList())
        assertThat(contentBuilds).isEqualTo(0)
        // The same providers, and receipts no row draws: every row is the very one it was
        assertThat(changed(before, rows(factory))).isEqualTo(0)
        assertThat(unchanged(before, rows(factory))).isEqualTo(500)
    }

    @Test
    fun `an event the SDK maps again unchanged changes no row and builds no content`() = runTest {
        val factory = factory()
        val items = timeline().toMutableList()
        factory.replaceWith(items.toList())
        val before = rows(factory)
        resetCounts()
        items[42] = sdk.remap(items[42])
        factory.replaceWith(items.toList())
        assertThat(contentBuilds).isEqualTo(0)
        assertThat(changed(before, rows(factory))).isEqualTo(0)
        assertThat(unchanged(before, rows(factory))).isEqualTo(500)
    }

    @Test
    fun `a shield that changes alone remakes its row only, which shows it`() = runTest {
        val factory = factory()
        val items = timeline().toMutableList()
        factory.replaceWith(items.toList())
        val before = rows(factory)
        resetCounts()
        items[42] = sdk.remap(items[42], shield = MessageShield.UnknownDevice(isCritical = true))
        factory.replaceWith(items.toList())
        val after = rows(factory)
        assertThat(contentBuilds).isEqualTo(0)
        assertThat(changed(before, after)).isEqualTo(1)
        val row = after.first { (it as TimelineItem.Event).id == UniqueId("e42") } as TimelineItem.Event
        assertThat(row.messageShield?.shield).isEqualTo(MessageShield.UnknownDevice(isCritical = true))
        // And the row differs from the one before, so Compose draws it again
        assertThat(row).isNotEqualTo(before.first { (it as TimelineItem.Event).id == UniqueId("e42") })
    }

    @Test
    fun `a receipt and a shield that change in one re-send remake its row only, which shows the shield`() = runTest {
        // The live timeline's config, which ignores the receipt but not the shield
        val factory = factory(computeReadReceipts = false)
        val items = timeline().toMutableList()
        factory.replaceWith(items.toList())
        val before = rows(factory)
        resetCounts()
        items[42] = sdk.remap(items[42], shield = MessageShield.UnknownDevice(isCritical = true)) {
            copy(receipts = persistentListOf(Receipt(senders[1], 2)))
        }
        factory.replaceWith(items.toList())
        val after = rows(factory)
        assertThat(contentBuilds).isEqualTo(0)
        assertThat(changed(before, after)).isEqualTo(1)
        val row = after.first { (it as TimelineItem.Event).id == UniqueId("e42") } as TimelineItem.Event
        assertThat(row.messageShield?.shield).isEqualTo(MessageShield.UnknownDevice(isCritical = true))
    }

    @Test
    fun `a hidden event builds nothing and changes no row`() = runTest {
        val factory = factory()
        val items = timeline()
        factory.replaceWith(items)
        val before = rows(factory)
        resetCounts()
        factory.replaceWith(items + hiddenToolsEvent(500))
        factory.replaceWith(items + hiddenToolsEvent(500) + message(501, senders[0]))
        assertThat(contentBuilds).isEqualTo(1)
        assertThat(unchanged(before, rows(factory).drop(1))).isAtLeast(499)
    }

    @Test
    fun `the room becoming a DM builds no content and copies no row`() = runTest {
        val factory = factory()
        factory.replaceWith(timeline())
        val before = rows(factory)
        resetCounts()
        factory.setIsDm(true)
        assertThat(contentBuilds).isEqualTo(0)
        assertThat(changed(before, rows(factory))).isEqualTo(0)
        assertThat(unchanged(before, rows(factory))).isEqualTo(500)
    }

    @Test
    fun `a burst of fifty updates within 50 ms makes at most two builds`() = runTest {
        val factory = factory()
        val items = timeline(count = 100)
        var builds = 0
        val burst = flow {
            repeat(50) {
                emit(items + (0..it).map { n -> message(100 + n, senders[0]) })
                delay(0.9.milliseconds)
            }
        }
        burst.throttleLatest(50.milliseconds).collect {
            factory.replaceWith(it)
            builds++
        }
        assertThat(builds).isAtMost(2)
        // And the last state is the one shown
        assertThat(rows(factory).first().let { (it as TimelineItem.Event).id }).isEqualTo(UniqueId("e149"))
    }

    private fun TestScope.factory(computeReactions: Boolean = false, computeReadReceipts: Boolean = false) = aTimelineItemsFactory(
        config = TimelineItemsFactoryConfig(computeReadReceipts = computeReadReceipts, computeReactions = computeReactions),
        textPillificator = FakeTextPillificator { text, _ ->
            contentBuilds++
            text
        },
    )

    /** Runs of four bubbles of one sender, a minute apart. */
    private fun timeline(count: Int = 500): List<MatrixTimelineItem> = (0 until count).map { message(it, senders[it / 4 % senders.size]) }

    private fun message(index: Int, sender: UserId) = sdk.map(
        uniqueId = UniqueId("e$index"),
        event = anEventTimelineItem(sender = sender, timestamp = index * 60_000L, content = aMessageContent("Message $index")),
        debugInfo = noDebugInfo(),
    )

    private fun hiddenToolsEvent(index: Int): MatrixTimelineItem.Event {
        val agent = senders[2].value
        val json = """{"type":"com.spiral.tools","sender":"$agent","state_key":"$agent","content":{"by":"@alice:server.org","tools":[],"changes":[]}}"""
        return sdk.map(
            uniqueId = UniqueId("e$index"),
            event = anEventTimelineItem(
                sender = senders[2],
                timestamp = index * 60_000L,
                content = StateContent(agent, OtherState.Custom("com.spiral.tools")),
            ),
            debugInfo = TimelineItemDebugInfo(model = "", originalJson = json, latestEditedJson = null),
        )
    }

    private suspend fun rows(factory: TimelineItemsFactory): ImmutableList<TimelineItem> = factory.timelineItems.first()

    /** Rows of [after] that are not the very instances of [before]: made again or copied, so compared and maybe recomposed. */
    private fun changed(before: List<TimelineItem>, after: List<TimelineItem>): Int = after.size - unchanged(before, after)

    /** Rows of [after] that are the very instances of [before]: not rebuilt, not copied, not recomposed. */
    private fun unchanged(before: List<TimelineItem>, after: List<TimelineItem>): Int {
        val old = before.associateBy { (it as TimelineItem.Event).id }
        return after.count { old[(it as TimelineItem.Event).id] === it }
    }

    private fun resetCounts() {
        contentBuilds = 0
    }

    private companion object {
        val noDebugInfo = TimelineItemDebugInfoProvider { TimelineItemDebugInfo(model = "", originalJson = null, latestEditedJson = null) }
    }
}
