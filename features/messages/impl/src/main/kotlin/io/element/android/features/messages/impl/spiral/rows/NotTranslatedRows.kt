/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.spiral.timeline.NotTranslated
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/**
 * What the «Not translated» line needs of every SDK event, rows or not (docs/DESIGNS/skipped-translation-marker.md § 5): the markers, our
 * agents' Tool outputs and the messages. Only an agent's unknown event or reply has its JSON read, once while it stays the same.
 */
internal class NotTranslatedFacts(private val sessionId: SessionId) {
    private data class Key(val eventId: EventId?, val content: EventContent)

    private val cache = HashMap<UniqueId, Pair<Key, NotTranslated.Event?>>()
    private var events: List<NotTranslated.Event> = emptyList()

    // The items found to be markers: the SDK redacts one in place and drops its JSON, so a removed marker can't say what it was
    private val knownMarkers = HashSet<UniqueId>()

    /** Whether the item was a marker when this timeline last read it, so that its removal leaves no «Message deleted» row. */
    fun isKnownMarker(id: UniqueId): Boolean = id in knownMarkers

    /** Whether any marker is there, trusted or not: the room's members are worth loading then. */
    val hasMarkers: Boolean get() = events.any { it is NotTranslated.Event.SkipMarker }

    /** @param items the timeline's, all of them. */
    fun update(items: List<MatrixTimelineItem>) {
        val present = HashSet<UniqueId>(items.size)
        events = items.mapNotNull { item ->
            val event = (item as? MatrixTimelineItem.Event)?.event ?: return@mapNotNull null
            present.add(item.uniqueId)
            val key = Key(event.eventId, event.content)
            val cached = cache[item.uniqueId]
            if (cached != null && cached.first == key) {
                cached.second
            } else {
                factOf(item.uniqueId, event).also { cache[item.uniqueId] = key to it }
            }
        }
        if (cache.size > present.size) cache.keys.retainAll(present)
        if (knownMarkers.size > 0) knownMarkers.retainAll(present)
    }

    /** The messages with the line; none while [joinedMembers] aren't known. */
    fun parents(joinedMembers: Set<String>?): Set<String> = NotTranslated.parents(events, joinedMembers, sessionId.value)

    private fun factOf(id: UniqueId, event: EventTimelineItem): NotTranslated.Event? {
        val sender = event.sender.value
        val content = event.content
        val isAgent = SpiralAgentId.isLocalAgent(sender, sessionId.value)
        val json = { event.timelineItemDebugInfoProvider().originalJson }
        return when {
            content == UnknownContent -> marker(id, json(), sender, isAgent)
            content is MessageContent && isAgent && content.inReplyTo != null ->
                NotTranslated.toolOutputParent(json())?.let { NotTranslated.Event.ToolOutput(sender, it) } ?: message(event)
            content is MessageContent -> message(event)
            // Maybe a translation still decrypting: it answers the message as one would
            content is UnableToDecryptContent && isAgent -> NotTranslated.undecryptableReplyParent(json())?.let { NotTranslated.Event.ToolOutput(sender, it) }
            else -> null
        }
    }

    /** Any sender's marker is remembered, a person's forged one too; only an agent's counts. */
    private fun marker(id: UniqueId, json: String?, sender: String, isAgent: Boolean): NotTranslated.Event? {
        if (!NotTranslated.isMarkerType(json)) return null
        knownMarkers.add(id)
        if (!isAgent) return null
        return NotTranslated.parseMarker(json)?.let { NotTranslated.Event.SkipMarker(sender, it) }
    }

    private fun message(event: EventTimelineItem) = event.eventId?.let { NotTranslated.Event.Message(it.value, event.sender.value) }
}

/** The rows of the messages with the line, copied once and kept while their source row stays the same, so a pass doesn't redraw them. */
internal class NotTranslatedLines {
    private val marked = HashMap<UniqueId, Pair<TimelineItem.Event, TimelineItem.Event>>()

    fun mark(rows: List<TimelineItem>, parents: Set<String>): List<TimelineItem> {
        if (parents.isEmpty()) {
            marked.clear()
            return rows
        }
        val present = HashSet<UniqueId>()
        val result = rows.map { row ->
            if (row !is TimelineItem.Event || row.eventId?.value !in parents) return@map row
            present.add(row.id)
            val cached = marked[row.id]
            if (cached != null && cached.first === row) {
                cached.second
            } else {
                row.copy(notTranslated = true).also { marked[row.id] = row to it }
            }
        }
        if (marked.size > present.size) marked.keys.retainAll(present)
        return result
    }
}

/**
 * Without the day separators that nothing newer stands under before the next one: a separator the SDK placed above an event that has no
 * row, such as a «Not translated» marker sent just after midnight. Rows are newest first.
 */
internal fun List<TimelineItem>.withoutEmptyDays(isDaySeparator: (TimelineItem) -> Boolean): List<TimelineItem> {
    var hasRowsSince = false
    var result: MutableList<TimelineItem>? = null
    forEachIndexed { index, row ->
        val isEmptyDay = isDaySeparator(row) && !hasRowsSince
        if (isEmptyDay && result == null) result = subList(0, index).toMutableList()
        if (!isEmptyDay) result?.add(row)
        when {
            isDaySeparator(row) -> hasRowsSince = false
            row is TimelineItem.Event || row is TimelineItem.GroupedEvents -> hasRowsSince = true
        }
    }
    return result ?: this
}
