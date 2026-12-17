/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import io.element.android.libraries.spiralrules.people.SpiralAgentId
import io.element.android.libraries.spiralrules.tools.TOOL_SKIPPED_EVENT_TYPE
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The «Not translated» line: an agent's `com.spiral.tool.skipped` marker says its translation Tool didn't run on a message
 * (`docs/DESIGNS/skipped-translation-marker.md` § 5 and its amendments). The marker has no row; its message gets one quiet line.
 */
object NotTranslated {
    /** The marker's event type, which every client builder also names as silent. */
    const val MARKER_TYPE = TOOL_SKIPPED_EVENT_TYPE

    private const val TRANSLATE = "translate"
    private const val REFERENCE = "m.reference"
    private const val TOOL_OUTPUT_KEY = "com.matrixagent.automation_output"
    private const val TOOL_OUTPUT_V1 = "v=1"

    /** What a marker's JSON says: the message it is about, and which Tool kinds didn't run there. */
    data class Marker(val parentEventId: String, val kinds: List<String>)

    /** An event of the room's timeline, as far as the line is concerned. */
    sealed interface Event {
        val sender: String

        /** A message that is there and not removed: the line only ever stands under one. */
        data class Message(val eventId: String, override val sender: String) : Event

        data class SkipMarker(override val sender: String, val marker: Marker) : Event

        /** A Tool's output, which answers [parentEventId]. */
        data class ToolOutput(override val sender: String, val parentEventId: String) : Event
    }

    /** The marker in an event's [json]; null for anything else, a removed marker included. Unknown kinds and fields are kept or ignored. */
    fun parseMarker(json: String?): Marker? {
        val event = json?.let(::parseJsonObject) ?: return null
        if (event.string("type") != MARKER_TYPE) return null
        val content = event["content"] as? JsonObject ?: return null
        val relation = content["m.relates_to"] as? JsonObject ?: return null
        if (relation.string("rel_type") != REFERENCE) return null
        val parent = relation.id("event_id", '$') ?: return null
        val kinds = ((content[MARKER_TYPE] as? JsonObject)?.get("kinds") as? JsonArray)?.mapNotNull { it.stringOrNull }.orEmpty()
        return Marker(parent, kinds)
    }

    /** The message a Tool's output in [json] answers; null when it isn't one. */
    fun toolOutputParent(json: String?): String? {
        val content = json?.let(::parseJsonObject)?.get("content") as? JsonObject ?: return null
        if (content.string(TOOL_OUTPUT_KEY) != TOOL_OUTPUT_V1) return null
        val inReplyTo = (content["m.relates_to"] as? JsonObject)?.get("m.in_reply_to") as? JsonObject
        return inReplyTo?.id("event_id", '$')
    }

    /**
     * The message an encrypted event in [json] replies to, which stays in the clear: an agent's reply this device can't decrypt yet may
     * be a translation, so it counts as one and no line shows above a translation that is still decrypting.
     */
    fun undecryptableReplyParent(json: String?): String? {
        val content = json?.let(::parseJsonObject)?.get("content") as? JsonObject ?: return null
        val inReplyTo = (content["m.relates_to"] as? JsonObject)?.get("m.in_reply_to") as? JsonObject
        return inReplyTo?.id("event_id", '$')
    }

    /** Whether [json] is a marker's, whatever its content: a removed one too, so it never becomes a «Message deleted» row. */
    fun isMarkerType(json: String?): Boolean = json?.let(::parseJsonObject)?.string("type") == MARKER_TYPE

    /**
     * The messages that get the line, one each however many markers or agents there are. A marker counts only from an agent of our server
     * that is a joined member of the room, with `translate` in its kinds, about a message of this timeline that isn't one of our agents'.
     * No line where any of our agents' translation answers the message (operator, 2026-12-04).
     *
     * @param events the room's timeline, in any order.
     * @param joinedMembers the room's joined members; null while they aren't known, which draws no line.
     * @param ownUserId mine, which says which server is ours.
     */
    fun parents(events: List<Event>, joinedMembers: Set<String>?, ownUserId: String): Set<String> {
        if (joinedMembers == null) return emptySet()
        val isAgent = { userId: String -> SpiralAgentId.isLocalAgent(userId, ownUserId) }
        val marked = events.asSequence()
            .filterIsInstance<Event.SkipMarker>()
            .filter { isAgent(it.sender) && it.sender in joinedMembers && TRANSLATE in it.marker.kinds }
            .mapTo(HashSet()) { it.marker.parentEventId }
        if (marked.isEmpty()) return emptySet()
        val answered = events.asSequence()
            .filterIsInstance<Event.ToolOutput>()
            .filter { isAgent(it.sender) }
            .mapTo(HashSet()) { it.parentEventId }
        return events.asSequence()
            .filterIsInstance<Event.Message>()
            .filter { it.eventId in marked && it.eventId !in answered && !isAgent(it.sender) }
            .mapTo(HashSet()) { it.eventId }
    }
}
