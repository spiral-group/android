/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.BubbleInk
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemFileContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemStickerContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.spiral.timeline.CallSummary
import org.junit.Test

/** W3 § 6.1 and § 6.2: what has a surface, what ink it takes, where its time goes. */
class SpiralBubbleStyleTest {
    private fun style(
        content: TimelineItemEventContent,
        isMine: Boolean = true,
        hasQuote: Boolean = false,
        inThread: Boolean = false,
        mode: Timeline.Mode = Timeline.Mode.Live,
        isLargeText: Boolean = false,
    ) = aTimelineItemEvent(
        isMine = isMine,
        content = content,
        inReplyTo = if (hasQuote) InReplyToDetails.Loading(AN_EVENT_ID) else null,
        threadInfo = if (inThread) TimelineItemThreadInfo.ThreadResponse(A_THREAD_ID) else null,
    ).bubbleStyle(mode, isLargeText, isSharingLocationNow = false)

    @Test
    fun `everything sent is blue, with its time over the text's last line`() {
        val text = style(aTimelineItemTextContent())
        assertThat(
            text
        ).isEqualTo(
            SpiralBubbleStyle(hasSurface = true, pictureReachesEdges = false, ink = BubbleInk.Solid, time = TimePlacement.Aligned, showsThreadMark = false)
        )
        assertThat(style(aTimelineItemTextContent(), isMine = false).ink).isEqualTo(BubbleInk.None)
    }

    @Test
    fun `what can't be shown is hollow when it is mine`() {
        assertThat(style(TimelineItemRedactedContent).ink).isEqualTo(BubbleInk.Hollow)
        assertThat(style(TimelineItemEncryptedContent(UnableToDecryptContent.Data.Unknown)).ink).isEqualTo(BubbleInk.Hollow)
        assertThat(style(TimelineItemRedactedContent, isMine = false).ink).isEqualTo(BubbleInk.None)
    }

    @Test
    fun `a picture alone has no bubble and no ink, and its time in a capsule`() {
        val photo = style(aTimelineItemImageContent())
        assertThat(
            photo
        ).isEqualTo(
            SpiralBubbleStyle(hasSurface = false, pictureReachesEdges = true, ink = BubbleInk.None, time = TimePlacement.Capsule, showsThreadMark = false)
        )
        val sticker = style(aTimelineItemStickerContent())
        assertThat(sticker.hasSurface to sticker.time).isEqualTo(false to TimePlacement.Capsule)
    }

    @Test
    fun `a caption, a quote or a thread mark gives a picture its bubble, and it still reaches the edges`() {
        val captioned = style(aTimelineItemImageContent(caption = "The cabin"))
        assertThat(listOf(captioned.hasSurface, captioned.pictureReachesEdges)).containsExactly(true, true)
        assertThat(captioned.ink to captioned.time).isEqualTo(BubbleInk.Solid to TimePlacement.Aligned)
        assertThat(style(aTimelineItemImageContent(), hasQuote = true).hasSurface).isTrue()
        assertThat(style(aTimelineItemImageContent(), inThread = true).hasSurface).isTrue()
    }

    @Test
    fun `a thread mark shows in the room, not in the thread itself`() {
        assertThat(style(aTimelineItemTextContent(), inThread = true).showsThreadMark).isTrue()
        assertThat(style(aTimelineItemTextContent(), inThread = true, mode = Timeline.Mode.Thread(A_THREAD_ID)).showsThreadMark).isFalse()
    }

    @Test
    fun `a file's time is beside it, and under it at large text sizes, a poll's always under it`() {
        assertThat(style(aTimelineItemFileContent()).time).isEqualTo(TimePlacement.Aligned)
        assertThat(style(aTimelineItemFileContent(), isLargeText = true).time).isEqualTo(TimePlacement.Below)
        assertThat(style(aTimelineItemPollContent()).time).isEqualTo(TimePlacement.Below)
    }

    @Test
    fun `media the scanner refused is a card in its sender's bubble, blue with white on it when mine`() {
        assertThat(style(aTimelineItemImageContent()).blocked(isMine = true)).isEqualTo(
            SpiralBubbleStyle(hasSurface = true, pictureReachesEdges = false, ink = BubbleInk.Solid, time = TimePlacement.Aligned, showsThreadMark = false)
        )
        assertThat(style(aTimelineItemFileContent(), isMine = false).blocked(isMine = false).ink).isEqualTo(BubbleInk.None)
    }

    @Test
    fun `a post and a draft have a strip under them, the summary a row, and only the summary is a card`() {
        val post = style(
            SpiralPostContent(
                title = "Poll",
                appId = "tpl-poll",
                displayAspect = 4.0 / 3,
                runtime = "1",
                isRuntimeSupported = true,
                plainBody = "Where to?",
                eventId = null,
                senderId = UserId("@alice:server.org"),
            )
        )
        val draft = style(SpiralDraftContent(title = "Poll", version = 2, plainBody = "Where to?"))
        val summary = style(SpiralCallSummaryContent(CallSummary("Short call.", null, null, emptyList(), null, emptyList()), plainBody = "Short call."))
        for (it in listOf(post, draft, summary)) {
            assertThat(it.time).isEqualTo(TimePlacement.Below)
            assertThat(it.isInsetByContent).isTrue()
        }
        assertThat(listOf(post.isCard, draft.isCard, summary.isCard)).containsExactly(false, false, true).inOrder()
        assertThat(style(aTimelineItemTextContent()).isCard).isFalse()
    }
}
