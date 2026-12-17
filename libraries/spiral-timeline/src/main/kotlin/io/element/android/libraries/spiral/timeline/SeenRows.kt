/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** A row that draws an event. Its time is in milliseconds. */
data class SeenRow(
    val id: String,
    /** Null for a local echo. */
    val eventId: String?,
    val senderId: String,
    val timestamp: Long,
    /** The agent's echo of what I did myself. */
    val isToolChangeByMe: Boolean,
)

/**
 * The chat when a build of its timeline lands.
 *
 * @property isAtEnd of the live timeline, whether or not anyone looks.
 * @property isWatching at the end, with the chat in front of the person.
 * @property cameBackAt when the chat opened or the person last came back to it, in milliseconds. A row older than that was sent while they
 * were away, however late it gets here.
 * @property isNewShowing a "New" stands already: a row that arrives now belongs to what it marks.
 */
data class SeenMoment(
    val isAtEnd: Boolean,
    val isWatching: Boolean,
    val cameBackAt: Long,
    val isNewShowing: Boolean,
)

/** What a build added. */
data class Arrivals(
    val hasOwnRow: Boolean = false,
    val hasRowFromOthers: Boolean = false,
    /**
     * A limited sync cleared the timeline and filled it with the latest rows, under new ids. What came between was never loaded, and the SDK
     * has forgotten `m.fully_read`.
     */
    val isTimelineReplaced: Boolean = false,
    /** The first of the rows that reached the end with nobody looking. */
    val firstRowMissedAtEnd: String? = null,
)

/**
 * What has been seen of the room's live timeline, and so where "New" may stand and how far `m.fully_read` may go (W3 § 3).
 *
 * "New" marks what was unread when the person came in. It is never drawn above something they watched arrive, and it stands for the whole
 * visit. The SDK's marker alone can't do that: it follows `m.fully_read`, which moves only by a sync round trip.
 *
 * It knows no clock and no thread: the caller passes the time, and calls from one place at a time.
 */
class SeenRows(private val ownUserId: String) {
    /** What the timeline draws, as far as "New" is concerned. */
    sealed interface Item {
        data class Event(val row: SeenRow) : Item

        data class Fold(val rows: List<SeenRow>) : Item

        /** "New". */
        data object Marker : Item

        /** A day, a loader: no one's row. */
        data class Virtual(val id: String) : Item
    }

    private var rows = emptyList<SeenRow>()
    private var knownRowIds = emptySet<String>()

    /** Kept through a build with none, as a clear can land apart from what fills it again. A local echo survives a clear. */
    private var knownRemoteRowIds = emptySet<String>()

    /** The newest row watched arriving, or written with no "New" standing. */
    private var seenRowId: String? = null

    /** The furthest row read without it taking "New" down: the screen reached it, or it was written under "New". */
    private var furthestRowId: String? = null

    /** The newest row seen that the server has. */
    val newestSeenRow: SeenRow?
        get() = rows.subList(0, newestSeenIndex() + 1).lastOrNull { it.eventId != null }

    val hasRows: Boolean get() = rows.isNotEmpty()

    fun hasRow(eventId: String): Boolean = rows.any { it.eventId == eventId }

    /** Whether [rowId] is the newest row the server has. */
    fun isNewestRow(rowId: String): Boolean = rows.lastOrNull { it.eventId != null }?.id == rowId

    /** The newest row the server has at [rowId] or before it: a local echo on screen stands for what it follows. */
    fun serverRowAtOrBefore(rowId: String): SeenRow? {
        val index = rows.indexOfFirst { it.id == rowId }
        if (index < 0) return null
        return rows.subList(0, index + 1).lastOrNull { it.eventId != null }
    }

    /**
     * Takes a build of the timeline: its [rows] oldest first, folds opened up. A first load and a switch of timelines add nothing, and an
     * edit or a reaction changes no row's id. The same rows again add nothing either.
     */
    fun noteBuild(rows: List<SeenRow>, moment: SeenMoment, isSwitching: Boolean): Arrivals {
        val remoteRowIds = rows.filter { it.eventId != null }.map { it.id }.toSet()
        val isReplaced = remoteRowIds.isNotEmpty() && knownRemoteRowIds.isNotEmpty() && remoteRowIds.none { it in knownRemoteRowIds }
        val arrivals = when {
            isSwitching -> Arrivals(isTimelineReplaced = isReplaced)
            isReplaced -> Arrivals(hasRowFromOthers = rows.any(::isFromSomeoneElse), isTimelineReplaced = true)
            knownRowIds.isEmpty() -> Arrivals()
            else -> arrivals(rows, moment)
        }
        this.rows = rows
        knownRowIds = rows.map { it.id }.toSet()
        if (remoteRowIds.isNotEmpty()) knownRemoteRowIds = remoteRowIds
        return arrivals
    }

    private fun arrivals(rows: List<SeenRow>, moment: SeenMoment): Arrivals {
        var arrivals = Arrivals()
        var isNewShowing = moment.isNewShowing
        // Back-pagination only adds rows above the first known one.
        for (row in rows.dropWhile { it.id !in knownRowIds }) {
            if (row.id in knownRowIds) continue
            if (row.senderId == ownUserId) {
                arrivals = arrivals.copy(hasOwnRow = true)
                // It is read, but a "New" that stands isn't taken down by it.
                if (isNewShowing) noteRead(row.id, rows) else seenRowId = row.id
            } else if (isFromSomeoneElse(row)) {
                val isWatched = moment.isWatching && row.timestamp >= moment.cameBackAt
                if (isWatched && !isNewShowing) seenRowId = row.id else isNewShowing = true
                val missed = row.id.takeIf { !isWatched && moment.isAtEnd }
                arrivals = arrivals.copy(hasRowFromOthers = true, firstRowMissedAtEnd = arrivals.firstRowMissedAtEnd ?: missed)
            }
        }
        return arrivals
    }

    /** A row has come into view. Whether that is further than before; anything that isn't a row is nothing. */
    fun noteOnScreen(rowId: String): Boolean = noteRead(rowId, rows)

    /** Everything read is seen: a "New" above it goes, and what arrives next is marked afresh. */
    fun endVisit() {
        rows.getOrNull(newestSeenIndex())?.let { seenRowId = it.id }
    }

    /**
     * The event `m.fully_read` should move to, when more than it has been seen. Never backwards.
     *
     * @param currentEventId where it stands.
     * @param currentDate when that event was sent, which places one that has no row.
     */
    fun fullyReadTarget(currentEventId: String?, currentDate: Long?): String? {
        val seen = newestSeenRow ?: return null
        val currentIndex = currentEventId?.let { id -> rows.indexOfFirst { it.eventId == id } } ?: -1
        val isFurther = when {
            currentIndex >= 0 -> rows.indexOfFirst { it.id == seen.id } > currentIndex
            currentDate != null -> seen.timestamp > currentDate
            else -> true
        }
        return seen.eventId.takeIf { isFurther }
    }

    /** Whether an event sent at [sentAt] lies among the loaded rows, or behind them all where they reach the timeline's start. */
    fun isAmongRows(sentAt: Long, hasReachedStart: Boolean): Boolean {
        val oldest = rows.firstOrNull { it.eventId != null } ?: return false
        return hasReachedStart || oldest.timestamp <= sentAt
    }

    /**
     * The items with "New" where it belongs: above the first unseen row from someone else. One further down is the SDK's to move. The SDK's
     * marker goes first when no row from someone else follows it: it would mark nothing new.
     *
     * @param items oldest first.
     * @param rowLessSentAt when the event `m.fully_read` is on was sent, if that event has no row: the SDK makes no marker for it.
     */
    fun placeMarker(items: List<Item>, rowLessSentAt: Long?): List<Item> {
        val placed = items.toMutableList()
        val sdkMarker = placed.indexOf(Item.Marker)
        if (sdkMarker >= 0 && placed.subList(sdkMarker + 1, placed.size).none { item -> item.rows().any(::isFromSomeoneElse) }) {
            placed.removeAt(sdkMarker)
        }
        if (rowLessSentAt != null && Item.Marker !in placed) {
            val firstUnread = placed.indexOfFirst { item -> item.rows().any { isFromSomeoneElse(it) && it.timestamp > rowLessSentAt } }
            if (firstUnread >= 0) placed.add(firstUnread, Item.Marker)
        }
        val markerIndex = placed.indexOf(Item.Marker)
        val seenIndex = seenRowId?.let { id -> placed.indexOfLast { item -> item.rows().any { it.id == id } } } ?: -1
        if (markerIndex < 0 || markerIndex >= seenIndex) return placed
        placed.removeAt(markerIndex)
        // The removal moved the seen row up by one, so this is what follows it.
        val firstUnseen = (seenIndex until placed.size).firstOrNull { index -> placed[index].rows().any(::isFromSomeoneElse) }
        if (firstUnseen != null) placed.add(firstUnseen, Item.Marker)
        return placed
    }

    private fun newestSeenIndex(): Int = rows.indexOfLast { it.id == seenRowId || it.id == furthestRowId }

    private fun noteRead(rowId: String, rows: List<SeenRow>): Boolean {
        val index = rows.indexOfFirst { it.id == rowId }
        val furthestIndex = rows.indexOfFirst { it.id == furthestRowId }
        val isFurther = index > furthestIndex
        if (isFurther) furthestRowId = rowId
        return isFurther
    }

    private fun isFromSomeoneElse(row: SeenRow): Boolean = row.senderId != ownUserId && !row.isToolChangeByMe

    private fun Item.rows(): List<SeenRow> = when (this) {
        is Item.Event -> listOf(row)
        is Item.Fold -> rows
        Item.Marker, is Item.Virtual -> emptyList()
    }
}
