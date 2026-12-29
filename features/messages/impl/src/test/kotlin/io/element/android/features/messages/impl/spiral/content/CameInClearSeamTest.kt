/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.aTimelineItemContentFactory
import io.element.android.features.messages.impl.spiral.rows.ContentMemo
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The fact that a post came in the clear, carried from the timeline's item to the row's content (rings-and-clear-posts-1.0.5 § B1): the
 * upstream factory's seam, and the memo that reuses a row's content, which must not keep it across a change of the fact.
 */
class CameInClearSeamTest {
    private val post = MessageContent(
        body = "Where to?",
        inReplyTo = null,
        isEdited = false,
        threadInfo = null,
        type = InteractivePostMessageType(
            body = "Where to?",
            appId = "tpl-poll",
            runtime = "1.2",
            title = "Poll",
            aspect = "4:3",
            stateChannel = "matrix",
            sha256 = "abc",
            source = MediaSource("mxc://server/a"),
        ),
    )

    @Test
    fun `the timeline's factory hands a post the fact that it came in the clear`() = runTest {
        val factory = aTimelineItemContentFactory()
        val clear = factory.create(anEventTimelineItem(content = post, cameInClear = true))
        val encrypted = factory.create(anEventTimelineItem(content = post, cameInClear = false))
        assertThat((clear as SpiralPostContent).cameInClear).isTrue()
        assertThat((encrypted as SpiralPostContent).cameInClear).isFalse()
    }

    @Test
    fun `the memo makes a row's content again when only the fact that it came in the clear changed`() = runTest {
        val memo = ContentMemo()
        val made = mutableListOf<Boolean>()
        suspend fun row(cameInClear: Boolean): TimelineItemEventContent {
            val event = anEventTimelineItem(content = post, cameInClear = cameInClear)
            return memo.get(UniqueId("row"), event) {
                made += cameInClear
                SpiralPostContent("Poll", "tpl-poll", 1.0, "1.2", true, "Where to?", event.eventId, event.sender, cameInClear = cameInClear)
            }
        }
        row(cameInClear = false)
        row(cameInClear = false)
        assertThat((row(cameInClear = true) as SpiralPostContent).cameInClear).isTrue()
        assertThat(made).containsExactly(false, true).inOrder()
    }
}
