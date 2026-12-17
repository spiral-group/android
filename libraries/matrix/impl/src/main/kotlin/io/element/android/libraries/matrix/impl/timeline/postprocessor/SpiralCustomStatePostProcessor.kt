/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.postprocessor

import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent

/**
 * Drops the custom state events but the one Spiral shows, which the SDK's filter can't tell apart.
 */
class SpiralCustomStatePostProcessor {
    fun process(items: List<MatrixTimelineItem>): List<MatrixTimelineItem> = items.filterNot { it.isOtherCustomState() }

    private fun MatrixTimelineItem.isOtherCustomState(): Boolean {
        val content = (this as? MatrixTimelineItem.Event)?.event?.content as? StateContent
        val state = content?.content as? OtherState.Custom ?: return false
        return state.eventType != TOOLS_EVENT_TYPE
    }

    private companion object {
        const val TOOLS_EVENT_TYPE = "com.spiral.tools"
    }
}
