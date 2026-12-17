/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.room

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.room.StateEventType
import io.element.android.libraries.matrix.api.room.join.JoinRule
import uniffi.matrix_sdk_ui.MembershipChangeFilter
import uniffi.matrix_sdk_ui.TimelineEventCondition
import uniffi.matrix_sdk_ui.TimelineEventFilter

/**
 * Element's filter, but for three rules:
 * - custom state events come through, as the timeline shows `com.spiral.tools`. The SDK has no "custom, except": the other
 *   types are dropped by `SpiralCustomStatePostProcessor`;
 * - so do leaves (kicks too) in rooms that are not invite-only and not encrypted, as a departed agent has no tools. Bans always come through;
 * - changes of the pinned messages don't, as on iOS.
 */
@ContributesBinding(AppScope::class, replaces = [RustTimelineEventFilterFactory::class])
class SpiralTimelineEventFilterFactory : TimelineEventFilterFactory {
    private val upstream = RustTimelineEventFilterFactory()

    override fun create(
        joinRule: JoinRule?,
        isEncrypted: Boolean?,
        excludedStateTypes: List<StateEventType>,
    ): TimelineEventFilter? {
        return when (val filter = upstream.create(joinRule, isEncrypted, excludedStateTypes + StateEventType.RoomPinnedEvents)) {
            is TimelineEventFilter.Exclude -> TimelineEventFilter.Exclude(filter.v1.filterNot { it.isLetThrough() })
            is TimelineEventFilter.Include, null -> filter
        }
    }

    private fun TimelineEventCondition.isLetThrough(): Boolean = when (this) {
        is TimelineEventCondition.AnyCustomStateEvent -> true
        is TimelineEventCondition.MembershipChange -> v1 == MembershipChangeFilter.LEAVE
        else -> false
    }
}
