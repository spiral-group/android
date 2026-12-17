/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import dev.zacsweers.metro.Inject
import io.element.android.features.messages.impl.spiral.content.SpiralContentFactory
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName

/** Which events have no row at all, decided before any content is made (W3 § 2.1, A15 § 6.7). */
@Inject
class SpiralRows(private val contentFactory: SpiralContentFactory) {
    /**
     * What a state event or an unknown one is, before upstream makes any content: [SpiralContentFactory.Result.Hidden] for no row,
     * a row for a tools event, upstream's for the rest. Hidden here: another custom state, a tools event that changed nothing or that
     * isn't an agent of this server speaking for itself, any unknown event but the tools' stand-in. The create row and my own join in a
     * DM are the rows pass's, which knows whether the room is one.
     */
    fun classify(event: EventTimelineItem): SpiralContentFactory.Result {
        val content = event.content
        if (content !is StateContent && content != UnknownContent) return SpiralContentFactory.Result.Upstream
        // The only events whose JSON is read, once per build: the caller keeps the row it gives
        return contentFactory.create(
            content = content,
            eventId = event.eventId,
            sender = event.sender,
            senderName = event.senderProfile.getDisambiguatedDisplayName(event.sender),
            timestamp = event.timestamp,
            rawJson = { event.timelineItemDebugInfoProvider().originalJson },
        )
    }
}
