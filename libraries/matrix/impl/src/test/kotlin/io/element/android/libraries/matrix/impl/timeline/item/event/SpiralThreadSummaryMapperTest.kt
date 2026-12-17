/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.item.event

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import org.junit.Test
import org.matrix.rustcomponents.sdk.EmbeddedEventDetails
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeContent
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.TextMessageContent
import org.matrix.rustcomponents.sdk.ThreadSummary
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.MessageContent as RustMessageContent

/** W3 § 6.4: opening a thread makes the SDK keep an empty summary, which is no thread. */
class SpiralThreadSummaryMapperTest {
    @Test
    fun `a summary without replies is no thread`() {
        assertThat(threadInfo(replies = 0u)).isNull()
    }

    @Test
    fun `a summary with a reply is a thread root`() {
        assertThat(threadInfo(replies = 1u)).isInstanceOf(EventThreadInfo.ThreadRoot::class.java)
    }

    private fun threadInfo(replies: ULong): EventThreadInfo? {
        val content = TimelineEventContentMapper().map(
            TimelineItemContent.MsgLike(
                MsgLikeContent(
                    kind = MsgLikeKind.Message(
                        RustMessageContent(MessageType.Text(TextMessageContent("Hi", null)), body = "Hi", isEdited = false, mentions = null)
                    ),
                    threadRoot = null,
                    inReplyTo = null,
                    threadSummary = FakeThreadSummary(replies),
                )
            )
        )
        return (content as MessageContent).threadInfo
    }

    private class FakeThreadSummary(private val replies: ULong) : ThreadSummary(NoHandle) {
        override fun numReplies(): ULong = replies
        override fun latestEvent(): EmbeddedEventDetails = EmbeddedEventDetails.Unavailable
        override fun close() = Unit
        override fun destroy() = Unit
    }
}
