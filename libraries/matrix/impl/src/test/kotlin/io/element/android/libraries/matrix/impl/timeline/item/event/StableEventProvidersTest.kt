/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.item.event

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShield
import io.element.android.libraries.matrix.impl.core.RustSendHandle
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustEventTimelineItem
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustTimelineItemContentMsgLike
import io.element.android.libraries.matrix.impl.fixtures.factories.anEventTimelineItemDebugInfo
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiLazyTimelineItemProvider
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSendHandle
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiTimelineItem
import io.element.android.libraries.matrix.impl.timeline.createMatrixTimelineDiffProcessor
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.EventOrTransactionId
import org.matrix.rustcomponents.sdk.LazyTimelineItemProvider
import org.matrix.rustcomponents.sdk.MsgLikeContent
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.OtherState
import org.matrix.rustcomponents.sdk.Receipt
import org.matrix.rustcomponents.sdk.ShieldState
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItemContent
import uniffi.matrix_sdk_ui.TimelineEventShieldStateCode

/** A15 § 10.2: an event the SDK sends again keeps its providers, which read the SDK's latest data, for as long as it is in the timeline. */
class StableEventProvidersTest {
    private val timelineItems = MutableStateFlow<List<MatrixTimelineItem>>(emptyList())
    private val eventProviders = rustEventProviders()

    @Test
    fun `an event sent again unchanged equals the one before, with the same providers`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        processor.postDiffs(listOf(TimelineDiff.Reset(listOf(anItem("a", FakeFfiLazyTimelineItemProvider())))))
        val before = event(0)

        processor.postDiffs(listOf(TimelineDiff.Set(0u, anItem("a", FakeFfiLazyTimelineItemProvider()))))
        val after = event(0)

        assertThat(after).isEqualTo(before)
        assertThat(after.sendHandleProvider).isSameInstanceAs(before.sendHandleProvider)
        assertThat(after.timelineItemDebugInfoProvider).isSameInstanceAs(before.timelineItemDebugInfoProvider)
    }

    @Test
    fun `a receipt that moves changes only the receipts, not the providers`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        processor.postDiffs(listOf(TimelineDiff.Reset(listOf(anItem("a", FakeFfiLazyTimelineItemProvider())))))
        val before = event(0)

        processor.postDiffs(
            listOf(TimelineDiff.Set(0u, anItem("a", FakeFfiLazyTimelineItemProvider(), receipts = mapOf("@bob:server" to Receipt(2u)))))
        )
        val after = event(0)

        assertThat(after.copy(receipts = before.receipts)).isEqualTo(before)
        assertThat(after.receipts).isNotEqualTo(before.receipts)
    }

    @Test
    fun `a shield that changes alone makes the event differ`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        processor.postDiffs(listOf(TimelineDiff.Reset(listOf(anItem("a", FakeFfiLazyTimelineItemProvider())))))
        val before = event(0)

        processor.postDiffs(listOf(TimelineDiff.Set(0u, anItem("a", FakeFfiLazyTimelineItemProvider(shieldsState = unverified)))))
        val after = event(0)

        assertThat(before.messageShield).isNull()
        assertThat(after.messageShield).isEqualTo(MessageShield.UnverifiedIdentity(isCritical = true))
        assertThat(after).isNotEqualTo(before)
    }

    @Test
    fun `the providers of an earlier mapping read the latest send handle and debug info`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        processor.postDiffs(listOf(TimelineDiff.Reset(listOf(anItem("a", FakeFfiLazyTimelineItemProvider(sendHandle = FakeFfiSendHandle()))))))
        val earlier = event(0)

        val latestHandle = FakeFfiSendHandle()
        val latest = FakeFfiLazyTimelineItemProvider(
            debugInfo = anEventTimelineItemDebugInfo(model = "latest"),
            shieldsState = unverified,
            sendHandle = latestHandle,
        )
        processor.postDiffs(listOf(TimelineDiff.Set(0u, anItem("a", latest))))

        assertThat((earlier.sendHandleProvider() as RustSendHandle).inner).isSameInstanceAs(latestHandle)
        assertThat(earlier.timelineItemDebugInfoProvider().model).isEqualTo("latest")
    }

    @Test
    fun `the shield is the one rows show, not the strict one`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        // A weaker problem only a strict read reports: rows don't show it
        val lazyProvider = FakeFfiLazyTimelineItemProvider(
            shieldsState = ShieldState.None,
            strictShieldsState = ShieldState.Grey(TimelineEventShieldStateCode.UNSIGNED_DEVICE),
        )
        processor.postDiffs(listOf(TimelineDiff.Reset(listOf(anItem("a", lazyProvider)))))
        assertThat(event(0).messageShield).isNull()

        val both = FakeFfiLazyTimelineItemProvider(
            shieldsState = unverified,
            strictShieldsState = ShieldState.Grey(TimelineEventShieldStateCode.UNSIGNED_DEVICE),
        )
        processor.postDiffs(listOf(TimelineDiff.Set(0u, anItem("a", both))))
        assertThat(event(0).messageShield).isEqualTo(MessageShield.UnverifiedIdentity(isCritical = true))
    }

    /**
     * The factory makes a tools row once from the event's original JSON, read through the debug info provider, and keeps it while the
     * event stays equal. That rests on the SDK changing an event's JSON only with fields the event is compared by: an event's content is
     * immutable on the server, so its JSON changes when the local echo is sent (the event id arrives) or when it is redacted. A re-send
     * with equal fields brings the same JSON, and the provider of the kept event reads it.
     */
    @Test
    fun `a tools event changes its JSON only with fields it is compared by`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        val json = """{"type":"com.spiral.tools","content":{"tools":[]}}"""
        val toolsContent = TimelineItemContent.State(stateKey = "@assistant-dan:server", content = OtherState.Custom("com.spiral.tools"))
        fun tools(id: EventOrTransactionId, json: String?, content: TimelineItemContent = toolsContent) = anItem(
            uniqueId = "t",
            lazyProvider = FakeFfiLazyTimelineItemProvider(debugInfo = anEventTimelineItemDebugInfo(originalJson = json)),
            eventOrTransactionId = id,
            content = content,
        )
        val localEcho = EventOrTransactionId.TransactionId("txn")
        val sent = EventOrTransactionId.EventId("\$tools")
        processor.postDiffs(listOf(TimelineDiff.Reset(listOf(tools(localEcho, json = null)))))
        val echo = event(0)

        processor.postDiffs(listOf(TimelineDiff.Set(0u, tools(sent, json))))
        val remote = event(0)
        assertThat(remote).isNotEqualTo(echo)

        // The same event again: equal, and its JSON the same, through the same provider
        processor.postDiffs(listOf(TimelineDiff.Set(0u, tools(sent, json))))
        assertThat(event(0)).isEqualTo(remote)
        assertThat(remote.timelineItemDebugInfoProvider().originalJson).isEqualTo(json)

        val redactedContent = TimelineItemContent.MsgLike(
            MsgLikeContent(kind = MsgLikeKind.Redacted, threadRoot = null, inReplyTo = null, threadSummary = null)
        )
        processor.postDiffs(listOf(TimelineDiff.Set(0u, tools(sent, """{"type":"com.spiral.tools","content":{}}""", redactedContent))))
        assertThat(event(0)).isNotEqualTo(remote)
    }

    @Test
    fun `events of their own have providers of their own`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        processor.postDiffs(
            listOf(TimelineDiff.Reset(listOf(anItem("a", FakeFfiLazyTimelineItemProvider()), anItem("b", FakeFfiLazyTimelineItemProvider()))))
        )
        assertThat(event(0).sendHandleProvider).isNotSameInstanceAs(event(1).sendHandleProvider)
    }

    @Test
    fun `an event that leaves takes its providers with it`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        processor.postDiffs(
            listOf(TimelineDiff.Reset(listOf(anItem("a", FakeFfiLazyTimelineItemProvider()), anItem("b", FakeFfiLazyTimelineItemProvider()))))
        )
        assertThat(eventProviders.size).isEqualTo(2)

        processor.postDiffs(listOf(TimelineDiff.Remove(0u)))
        assertThat(eventProviders.size).isEqualTo(1)

        // Replaced by another item in one batch: the old one's set goes, the new one's stays
        processor.postDiffs(listOf(TimelineDiff.Set(0u, anItem("c", FakeFfiLazyTimelineItemProvider()))))
        assertThat(eventProviders.size).isEqualTo(1)
        val kept = event(0).sendHandleProvider
        processor.postDiffs(listOf(TimelineDiff.Set(0u, anItem("c", FakeFfiLazyTimelineItemProvider()))))
        assertThat(event(0).sendHandleProvider).isSameInstanceAs(kept)

        processor.postDiffs(listOf(TimelineDiff.Clear))
        assertThat(eventProviders.size).isEqualTo(0)
    }

    @Test
    fun `an event that comes back after it left gets new providers`() = runTest {
        val processor = createMatrixTimelineDiffProcessor(timelineItems, eventProviders = eventProviders)
        processor.postDiffs(listOf(TimelineDiff.Reset(listOf(anItem("a", FakeFfiLazyTimelineItemProvider())))))
        val before = event(0).sendHandleProvider
        processor.postDiffs(listOf(TimelineDiff.Clear))
        processor.postDiffs(listOf(TimelineDiff.PushBack(anItem("a", FakeFfiLazyTimelineItemProvider()))))
        assertThat(event(0).sendHandleProvider).isNotSameInstanceAs(before)
        assertThat(eventProviders.size).isEqualTo(1)
    }

    private fun event(index: Int): EventTimelineItem = (timelineItems.value[index] as MatrixTimelineItem.Event).event

    private fun anItem(
        uniqueId: String,
        lazyProvider: LazyTimelineItemProvider,
        receipts: Map<String, Receipt> = emptyMap(),
        eventOrTransactionId: EventOrTransactionId = EventOrTransactionId.EventId(AN_EVENT_ID.value),
        content: TimelineItemContent = aRustTimelineItemContentMsgLike(),
    ) = FakeFfiTimelineItem(
        asEventResult = aRustEventTimelineItem(
            lazyProvider = lazyProvider,
            readReceipts = receipts,
            eventOrTransactionId = eventOrTransactionId,
            content = content,
        ),
        uniqueId = uniqueId,
    )

    private companion object {
        val unverified = ShieldState.Red(TimelineEventShieldStateCode.UNVERIFIED_IDENTITY)
    }
}
