/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A reader's receipt. */
data class Reader(val userId: String, val timestamp: Long)

/** An event of the timeline, with a row or without. */
data class ProgressEvent(
    val id: String,
    val isOwnMessage: Boolean,
    /** False for a local echo and a failed send. */
    val isOnServer: Boolean,
    /** Newest first. */
    val receipts: List<Reader>,
)

/** How far a timeline has been read (W3 § 4). */
data class ReadProgressState(
    private val readersByEvent: Map<String, List<Reader>>,
    /** The own messages the server has that have a counted reader. */
    private val readOwnMessages: Set<String>,
) {
    /** Everyone who has reached the event, whoever got furthest first. */
    fun readersOf(id: String): List<Reader> = readersByEvent[id].orEmpty()

    /** Two ticks rather than one. */
    fun isRead(id: String): Boolean = id in readOwnMessages
}

/**
 * Who has read how far, for the ticks and for "Seen by". A receipt stands on the newest event its owner has read, with a bubble, with a row
 * or with neither, so this takes every event of the timeline and never the rows.
 */
class ReadProgress(private val ownUserId: String) {
    private val mutableState = MutableStateFlow(ReadProgressState(readersByEvent = emptyMap(), readOwnMessages = emptySet()))
    val state: StateFlow<ReadProgressState> = mutableState.asStateFlow()

    /**
     * @param events oldest first.
     * @param dmUserId the DM's other person; null when it isn't one.
     */
    fun update(events: List<ProgressEvent>, dmUserId: String?) {
        mutableState.value = of(events, dmUserId)
    }

    private fun of(events: List<ProgressEvent>, dmUserId: String?): ReadProgressState {
        val readersByEvent = mutableMapOf<String, List<Reader>>()
        val readOwnMessages = mutableSetOf<String>()
        val known = mutableSetOf<String>()
        // Shared by the events with nothing new between them.
        var readers = emptyList<Reader>()
        var hasCountedReader = false
        for (event in events.asReversed()) {
            val added = event.receipts.filter { it.userId != ownUserId && known.add(it.userId) }
            if (added.isNotEmpty()) {
                readers = readers + added
                hasCountedReader = hasCountedReader || added.any { countsAsRead(it.userId, dmUserId) }
            }
            if (!event.isOnServer) continue
            readersByEvent[event.id] = readers
            if (event.isOwnMessage && hasCountedReader) readOwnMessages += event.id
        }
        return ReadProgressState(readersByEvent, readOwnMessages)
    }

    /** An agent reads all it is in the room for, so in a chat with a person its receipt would speak for them. In its own DM it is the reader. */
    private fun countsAsRead(userId: String, dmUserId: String?): Boolean = !SpiralAgentId.isLocalAgent(userId, ownUserId) || userId == dmUserId
}
