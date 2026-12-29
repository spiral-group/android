/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.calls

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The account's calls as Rust lists them for both apps (`SpiralCallHistory`, 1.0.5): which are listed, how they are grouped and ordered,
 * what the filter leaves, what counts as new, what can be deleted. The app draws and decides none of it.
 *
 * None of these values goes into a log: they say who called whom. Their `toString` says no name and no ID.
 */
interface SpiralCallHistory {
    /** A list of the calls [filter] leaves. Another filter is another subscription. Closing it ends it. */
    fun subscribe(filter: SpiralCallFilter): SpiralCallHistorySubscription

    /** The badge: the missed calls that are new, with or without a list. 0 is no badge. */
    val unseenMissed: Flow<Int>

    /**
     * Deletes the calls of a row, as it was drawn, on every device of the account; the chats keep their tiles. It fails only when this
     * device can't keep it, and then nothing is deleted.
     */
    suspend fun delete(callIds: List<EventId>): Result<Unit>

    /** Which of the calls the app itself keeps something of were deleted, on any device: asked after an update. */
    suspend fun deletedAmong(calls: List<SpiralCallQuery>): List<EventId>
}

interface SpiralCallHistorySubscription : AutoCloseable {
    /** The whole state, at each change; null until Rust's first. */
    val state: StateFlow<SpiralCallHistoryState?>

    /**
     * 50 more rows, as an update. Asked once for each time the person scrolls to the end, never for an update: there may be more
     * ([SpiralCallHistoryState.hasMore]) with none of them here yet, and each time Rust asks the server for about a hundred more calls. A list
     * too short to scroll goes on by itself. While the list is searched: 50 more of those that are found.
     */
    fun loadMore()

    /**
     * Searches the living list, at every letter: its rows are then those whose name, or a direct chat's handle, has [query] in it. Blank ends the
     * search, and the list is back as it was, with the rows it had loaded. Trimmed text only: [SpiralCallHistoryState.query] gives back what was
     * passed, and only a state that has it answers. The rows change in place. While the list is on the screen Rust reads older calls by itself,
     * until 50 rows are found or none is missing.
     *
     * Never on the main thread: Rust makes the list anew on the caller's.
     */
    fun setQuery(query: String)

    /**
     * Whether the person sees the list: while they do any list of the history, its missed calls are new no more, and the server is asked for the
     * calls it lacks. Another filter's list is set before this one is closed.
     */
    fun setOnScreen(isOnScreen: Boolean)

    /**
     * Ends the list and takes it off the screen (Rust's `destroy()`: without it the list lives on, and counts as seen). Closing it twice
     * is nothing, and so is what is asked of it afterwards. One more state may still come; Rust's listener must not hold the owner of the
     * subscription.
     */
    override fun close()
}

enum class SpiralCallFilter { All, Missed }

/**
 * @property rows newest first.
 * @property hasMore there are older rows for [SpiralCallHistorySubscription.loadMore], or there may be.
 * @property coverage how much of the account's history the rows are.
 * @property unreadCalls the rings whose keys haven't come, some never will: with any, an empty list isn't «no calls».
 * @property query what the rows answer, as it was given to [SpiralCallHistorySubscription.setQuery]; empty for no search. An update that was on
 * its way when the query changed still has the one before.
 */
data class SpiralCallHistoryState(
    val rows: List<SpiralCallRow>,
    val hasMore: Boolean,
    val coverage: SpiralCallCoverage,
    val unreadCalls: Int,
    val query: String,
) {
    /** Neither the query nor that there is one. */
    override fun toString(): String = "SpiralCallHistoryState(rows=${rows.size}, hasMore=$hasMore, $coverage, unreadCalls=$unreadCalls)"
}

/** What an empty list may say hangs on this: only [Complete] knows that there are no calls, and only with no [SpiralCallHistoryState.unreadCalls]. */
sealed interface SpiralCallCoverage {
    data object Loading : SpiralCallCoverage

    /** Some calls are missing, below these rows or between them, and are being asked of the server now. */
    data object Filling : SpiralCallCoverage

    /** Some calls are missing, and nothing is loading: it goes on once the list is scrolled to its end. */
    data object Resting : SpiralCallCoverage

    /** The rest waits for the network, and goes on by itself. */
    data object WaitingForNetwork : SpiralCallCoverage

    /** Everything back to [sinceMillis] is known, but for the rings that can't be read. */
    data class Complete(val sinceMillis: Long) : SpiralCallCoverage
}

/**
 * Neighbouring calls shown as one row.
 *
 * @property rowId the row's own, its oldest call's: it stays when a new call joins the row, and may change as older ones are read.
 * @property name what the row shows and the search looks in: a direct chat's other side, also after they left, else the chat's name, for a chat
 * nobody else is in any more the bare names of who was. Null when none is known, and the ID shows. One read later comes as an update.
 * @property calls newest first, never empty. The row shows the first.
 * @property tap what a tap on it does, decided by Rust: whoever can't be called back, for whatever reason, has their chat opened.
 * @property canDelete false while its call rings or runs.
 */
data class SpiralCallRow(
    val rowId: EventId,
    val name: String?,
    val calls: List<SpiralCallRecord>,
    val tap: SpiralCallTap,
    val canDelete: Boolean,
) {
    override fun toString(): String = "SpiralCallRow(${calls.size})"
}

sealed interface SpiralCallTap {
    /** Calls the chat's other side, voice or video. */
    data class CallBack(val kind: SpiralCall.Kind) : SpiralCallTap

    data object OpenChat : SpiralCallTap
}

data class SpiralCallRecord(
    /** The ring's event, the same on every device. */
    val callId: EventId,
    val roomId: RoomId,
    /** When it rang, by the server. */
    val rangMillis: Long,
    val call: SpiralCall,
    /** Who rang. */
    val callerUserId: UserId,
    /** The room is a direct chat, as it is now. */
    val isDm: Boolean,
    /** A direct chat's other side, a person or an assistant; null in a group, and in a chat with oneself. */
    val peerUserId: UserId?,
    val isAssistantCall: Boolean,
    /** Everyone seen joining, the own user too, assistants not. */
    val participantUserIds: List<UserId>,
    val assistantUserIds: List<UserId>,
) {
    override fun toString(): String = "SpiralCallRecord"
}

/** A call the app keeps something of. [rangMillis] where it is known: an old deletion is told by the time. */
data class SpiralCallQuery(
    val callId: EventId,
    val rangMillis: Long?,
) {
    override fun toString(): String = "SpiralCallQuery"
}
