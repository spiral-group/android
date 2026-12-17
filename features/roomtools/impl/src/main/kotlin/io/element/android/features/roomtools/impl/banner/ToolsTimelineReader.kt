/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolsTimelineEvent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.spiral.SpiralRoom
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.RoomMembershipContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import timber.log.Timber
import kotlin.reflect.KClass

/**
 * The loaded timeline as the SDK's tools rules read it (W6 § 6.1): one [ToolsTimelineEvent] per event, in the window's order, made once
 * per item and content and kept until the item leaves the window, when it is closed. The banner, the seed's re-read and its floor only
 * borrow them.
 *
 * The event's own JSON is a call into the SDK for each item, so it is taken where the rules read it, and handed to them as it is: a tools
 * state event, an unknown message (the stand-in for the state; whose it is, is the rules' to say) and a membership, whoever's. A
 * membership the timeline redacted live has no JSON left: the SDK reads it with the room's member state from the local store. Every
 * other event the server has echoed is its server time alone, which is all the rules read of it (the window's newest time). A local
 * echo, sent or not, has no server time yet: it gives no entry (nothing cached), as the SDK's entry without `origin_server_ts` counts
 * for no time; its remote echo, under the same item id, is read then.
 *
 * Not thread safe: [read] and [close] run one after the other, never while a rule borrows the events.
 */
class ToolsTimelineReader(
    private val ownUserId: String,
    private val rules: RoomToolsRules,
    private val room: SpiralRoom,
) : AutoCloseable {
    private val cache = HashMap<Pair<UniqueId, KClass<*>>, ToolsTimelineEvent>()

    // Stand-ins for a redacted membership the store couldn't read, lent to this read only: closed at the next read, never cached
    private val unsettled = mutableListOf<ToolsTimelineEvent>()

    suspend fun read(items: List<MatrixTimelineItem>): List<ToolsTimelineEvent> {
        closeUnsettled()
        val seen = HashSet<Pair<UniqueId, KClass<*>>>()
        val events = items.filterIsInstance<MatrixTimelineItem.Event>().mapNotNull { item ->
            val key = item.uniqueId to item.event.content::class
            seen += key
            cache[key] ?: when (val parsed = parse(item.event)) {
                is Parsed.Kept -> parsed.event.also { cache[key] = it }
                is Parsed.Unsettled -> parsed.event.also { unsettled += it }
                null -> null
            }
        }
        val gone = cache.keys - seen
        gone.forEach { cache.remove(it)?.close() }
        return events
    }

    override fun close() {
        closeUnsettled()
        cache.values.forEach { it.close() }
        cache.clear()
    }

    private fun closeUnsettled() {
        unsettled.forEach { it.close() }
        unsettled.clear()
    }

    private sealed interface Parsed {
        val event: ToolsTimelineEvent

        /** Read for good: kept until its item leaves the window. */
        class Kept(override val event: ToolsTimelineEvent) : Parsed

        /** A stand-in for this read: the room is asked again on the timeline's next diff. */
        class Unsettled(override val event: ToolsTimelineEvent) : Parsed
    }

    private suspend fun parse(event: EventTimelineItem): Parsed? {
        val content = event.content
        val eventId = event.eventId
        if (content is RoomMembershipContent) return eventId?.let { membership(event, it, content) }
        val json = when (content) {
            is StateContent -> if ((content.content as? OtherState.Custom)?.eventType == RoomToolsRules.STATE_TYPE) originalJson(event) else null
            // The message that stands in for the state, when the room refused it; the rules say whose counts
            UnknownContent -> originalJson(event)
            else -> null
        }
        return when {
            json != null -> Parsed.Kept(rules.timelineEvent(json, ownUserId))
            // A local echo's time is the phone's, even once sent: only the remote echo carries the server's
            event.isRemote -> Parsed.Kept(timeOnly(event))
            else -> null
        }
    }

    /**
     * A membership, whoever's, as its JSON: the rules read every one. One the timeline redacted live has no JSON left: the SDK reads it
     * with the room's member state. A store it couldn't read (SDK spiral.23) says neither «no membership» nor «still here»: the membership
     * stays unsettled for this read, and isn't kept, so the next diff asks the room again.
     */
    private suspend fun membership(event: EventTimelineItem, eventId: EventId, content: RoomMembershipContent): Parsed {
        val json = originalJson(event)
            ?: return rules.redactedMembership(room, eventId.value, content.userId.value, event.timestamp).fold(
                onSuccess = { Parsed.Kept(it) },
                onFailure = {
                    Timber.w("A redacted membership's member state couldn't be read; asking again on the next change: ${it.javaClass.simpleName}")
                    Parsed.Unsettled(rules.unsettledMembership(eventId.value, content.userId.value, event.timestamp, ownUserId))
                },
            )
        return Parsed.Kept(rules.timelineEvent(json, ownUserId))
    }

    private fun timeOnly(event: EventTimelineItem) = rules.timelineEvent("""{"origin_server_ts":${event.timestamp}}""", ownUserId)

    private fun originalJson(event: EventTimelineItem): String? = event.timelineItemDebugInfoProvider().originalJson
}
