/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextContent
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.spiral.timeline.AiNotice
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/**
 * A text of one of our agents with the server's word that it says it is AI. Only such a text has its JSON read, and once: the caller keeps
 * the content while the event's stays equal.
 */
internal fun TimelineItemEventContent.withAiNotice(event: EventTimelineItem, sessionId: SessionId): TimelineItemEventContent {
    if (this !is TimelineItemTextContent || !SpiralAgentId.isLocalAgent(event.sender.value, sessionId.value)) return this
    return if (AiNotice.isAsked(event.timelineItemDebugInfoProvider().originalJson)) copy(hasAiNotice = true) else this
}
