/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

/** A second tap within it is the same one. */
internal const val SECOND_TAP_MILLIS = 1_000L

/** A finger on its way to a row that isn't there any more lands within it. */
internal const val MOVED_ROWS_MILLIS = 500L

/**
 * A tap on a row rings someone's phone at once, so it counts only on a row that stood still under the finger, and once. Rows that come
 * under the others move nothing.
 *
 * @param now a clock that never goes back, in milliseconds.
 */
internal class CallTapGuard(private val now: () -> Long) {
    private var rows = emptyList<CallRowState>()
    private var above = emptyList<String>()
    private var movedAt: Long? = null
    private var calledAt: Long? = null

    /** The rows as they are drawn now, and what stands [above] them: the contacts of a search, whose buttons ring as well. */
    fun onRows(rows: List<CallRowState>, above: List<String> = emptyList()) {
        if (rows === this.rows && above == this.above) return
        val isFirst = this.rows.isEmpty() && this.above.isEmpty()
        val stoodStill = (isFirst || above == this.above) && this.rows.size <= rows.size && this.rows.indices.all { this.rows[it].isSameAs(rows[it]) }
        if (!stoodStill) movedAt = now()
        this.rows = rows
        this.above = above
    }

    /** A new call that joins a row changes its first call, and an older one that was just read its ID; either way it is the row it was. */
    private fun CallRowState.isSameAs(other: CallRowState) = id == other.id || newestCallId == other.newestCallId

    /** Whether the tap calls; asked once a tap, as one that does begins the time in which a second one doesn't. */
    fun allowsCall(isScrolling: Boolean): Boolean {
        val time = now()
        val isAllowed = !isScrolling && !movedAt.isWithin(MOVED_ROWS_MILLIS, time) && !calledAt.isWithin(SECOND_TAP_MILLIS, time)
        if (isAllowed) calledAt = time
        return isAllowed
    }

    /** Whether a call chosen by its name, on a row a screen reader has, is another one than the last: no finger to miss. */
    fun allowsNamedCall(): Boolean {
        val time = now()
        val isAllowed = !calledAt.isWithin(SECOND_TAP_MILLIS, time)
        if (isAllowed) calledAt = time
        return isAllowed
    }

    private fun Long?.isWithin(millis: Long, time: Long) = this != null && time - this < millis
}
