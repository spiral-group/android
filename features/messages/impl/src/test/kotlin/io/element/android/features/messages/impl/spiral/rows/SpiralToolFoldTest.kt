/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.ui.isToolChangesGroup
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.groups.TimelineItemGrouper
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemStateEventContent
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import org.junit.Test

/** W3 § 11: tools state rows fold with the room's other state rows; a fold of only them has its own title; the stand-in message doesn't fold. */
class SpiralToolFoldTest {
    private val state = SpiralToolRowContent(ToolsRow(listOf(ToolsRowLine.Updated), isByYou = false), agentName = "Nova", isState = true)
    private val standIn = state.copy(isState = false)

    @Test
    fun `tools state rows fold, and a fold of only them is titled as tools`() {
        val fold = TimelineItemGrouper().group(listOf(aTimelineItemEvent(content = state), aTimelineItemEvent(content = state))).single()
        assertThat((fold as TimelineItem.GroupedEvents).isToolChangesGroup()).isTrue()
    }

    @Test
    fun `mixed with another state row it is the room's fold`() {
        val fold = TimelineItemGrouper().group(listOf(aTimelineItemEvent(content = state), aTimelineItemEvent(content = aTimelineItemStateEventContent())))
        assertThat((fold.single() as TimelineItem.GroupedEvents).isToolChangesGroup()).isFalse()
    }

    @Test
    fun `the stand-in message doesn't fold`() {
        val rows = TimelineItemGrouper().group(listOf(aTimelineItemEvent(content = standIn), aTimelineItemEvent(content = standIn)))
        assertThat(rows.filterIsInstance<TimelineItem.GroupedEvents>()).isEmpty()
    }
}
