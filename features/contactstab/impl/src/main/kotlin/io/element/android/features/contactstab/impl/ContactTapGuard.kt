/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

/** A second tap within it is the same one. */
internal const val SECOND_TAP_MILLIS = 1_000L

/** A finger on its way to a row that isn't there any more lands within it. */
internal const val MOVED_ROWS_MILLIS = 500L

/**
 * A button of a row rings someone's phone, so a tap counts only when the rows stood still under the finger, and once.
 *
 * @param now a clock that never goes back, in milliseconds.
 */
internal class ContactTapGuard(private val now: () -> Long) {
    private var rows = emptyList<String>()
    private var movedAt: Long? = null
    private var calledAt: Long? = null

    /** What stands where, as it is drawn now. */
    fun onRows(rows: List<String>) {
        if (rows == this.rows) return
        // Rows that come under the others move nothing
        val stoodStill = this.rows.size <= rows.size && this.rows.indices.all { this.rows[it] == rows[it] }
        if (!stoodStill) movedAt = now()
        this.rows = rows
    }

    /** Asked once a tap, as one that calls begins the time in which a second one doesn't. */
    fun allowsCall(isScrolling: Boolean): Boolean = !isScrolling && !movedAt.isWithin(MOVED_ROWS_MILLIS) && allowsNamedCall()

    /** A call chosen by its name, on the row a screen reader has: no finger to miss, only a second one is held back. */
    fun allowsNamedCall(): Boolean {
        if (calledAt.isWithin(SECOND_TAP_MILLIS)) return false
        calledAt = now()
        return true
    }

    private fun Long?.isWithin(millis: Long) = this != null && now() - this < millis
}
