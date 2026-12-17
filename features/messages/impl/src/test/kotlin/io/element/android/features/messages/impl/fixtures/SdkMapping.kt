/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.fixtures

import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.TimelineItemDebugInfo
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShield
import io.element.android.libraries.matrix.impl.timeline.item.event.StableEventProviders

/**
 * What the SDK's mapper does each time it sends an event (A15 § 10.2): a new [EventTimelineItem] made from the SDK's latest data, with the
 * same providers for the same event, from the real [StableEventProviders], pointed at the new data.
 */
internal class SdkMapping {
    /** The SDK's lazy provider of one mapping: what the event's providers read until the next one. */
    class LazyData(val debugInfo: TimelineItemDebugInfo)

    val providers = StableEventProviders<LazyData>(
        readDebugInfo = { it.debugInfo },
        readSendHandle = { null },
    )

    /** [event] as the SDK maps it for [uniqueId], showing [shield]. */
    fun map(
        uniqueId: UniqueId,
        event: EventTimelineItem,
        shield: MessageShield? = event.messageShield,
        debugInfo: TimelineItemDebugInfo = event.timelineItemDebugInfoProvider(),
    ): MatrixTimelineItem.Event {
        val providers = providers.pointAt(uniqueId, LazyData(debugInfo))
        return MatrixTimelineItem.Event(
            uniqueId = uniqueId,
            event = event.copy(
                messageShield = shield,
                timelineItemDebugInfoProvider = providers.debugInfo,
                sendHandleProvider = providers.sendHandle,
            ),
        )
    }

    /** The event of [item] sent again by the SDK, changed by [change]. */
    fun remap(
        item: MatrixTimelineItem,
        shield: MessageShield? = (item as MatrixTimelineItem.Event).event.messageShield,
        change: EventTimelineItem.() -> EventTimelineItem = { this },
    ): MatrixTimelineItem.Event {
        val event = item as MatrixTimelineItem.Event
        return map(event.uniqueId, event.event.change(), shield)
    }
}
