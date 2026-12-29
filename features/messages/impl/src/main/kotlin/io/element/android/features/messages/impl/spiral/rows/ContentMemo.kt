/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails

/**
 * Reuses a row's content while what it was made from is equal (A15 § 3.3): a receipt that moves or a new reaction re-maps the event
 * but not its content, so its HTML isn't parsed again and its text view isn't reset.
 *
 * Only the factory's lock touches it.
 */
class ContentMemo {
    private data class Key(
        val content: EventContent,
        val sender: UserId,
        val senderProfile: ProfileDetails,
        val isEditable: Boolean,
        val eventId: EventId?,
        // A post's or a draft's fact that it came in the clear decides whether it runs (rings-and-clear-posts-1.0.5 § B1)
        val cameInClear: Boolean,
    )

    private val entries = HashMap<UniqueId, Pair<Key, TimelineItemEventContent>>()

    suspend fun get(id: UniqueId, event: EventTimelineItem, make: suspend () -> TimelineItemEventContent): TimelineItemEventContent {
        val key = Key(event.content, event.sender, event.senderProfile, event.isEditable, event.eventId, event.cameInClear)
        entries[id]?.let { (old, content) -> if (old == key) return content }
        return make().also { entries[id] = key to it }
    }

    /** Keeps only [ids], once the memo holds twice as many: an O(n) pass now and then rather than on every update. */
    fun retainOnly(ids: Collection<UniqueId>) {
        if (entries.size > 2 * ids.size) entries.keys.retainAll(ids.toHashSet())
    }

    /** A locale or a 12/24-hour change: upstream bakes formatted strings into some contents. */
    fun clear() = entries.clear()
}
