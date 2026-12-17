/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.postprocessor

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.virtual.VirtualTimelineItem
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import org.junit.Test

class SpiralCustomStatePostProcessorTest {
    private val sut = SpiralCustomStatePostProcessor()

    @Test
    fun `of the custom state events only the tools stay`() {
        val tools = event("1", StateContent("", OtherState.Custom("com.spiral.tools")))
        val other = event("2", StateContent("", OtherState.Custom("io.element.functional_members")))
        val similar = event("3", StateContent("", OtherState.Custom("com.spiral.tools.changed")))
        assertThat(sut.process(listOf(tools, other, similar))).containsExactly(tools)
    }

    @Test
    fun `everything else stays, in order`() {
        val items = listOf(
            MatrixTimelineItem.Virtual(UniqueId("0"), VirtualTimelineItem.ReadMarker),
            event("1", StateContent("", OtherState.RoomName("A name"))),
            event("2", aMessageContent()),
            MatrixTimelineItem.Other,
        )
        assertThat(sut.process(items)).isEqualTo(items)
    }

    private fun event(id: String, content: EventContent) = MatrixTimelineItem.Event(UniqueId(id), anEventTimelineItem(content = content))
}
