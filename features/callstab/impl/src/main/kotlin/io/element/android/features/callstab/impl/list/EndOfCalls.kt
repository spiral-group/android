/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

/**
 * Where a list stands.
 *
 * @property isScrolling it is under a finger, flies on, or goes by itself.
 * @property firstRow the first row in sight, by its place in the list.
 * @property offset how much of it is above.
 * @property hasMoreAtEnd the end is in sight, and there may be older calls after it.
 * @property isPushed a finger pushed it further than it goes. One that only brings the bar's chips back moves nothing of it either.
 */
internal data class ListMoment(val isScrolling: Boolean, val firstRow: Int, val offset: Int, val hasMoreAtEnd: Boolean, val isPushed: Boolean = false)

/**
 * Whether the person scrolled to the end: once a scroll, and only one that goes towards it, whatever else has the end in sight. Coming back up,
 * the way to the top on a second tap of the tab, and rows that come are none. One that can't go further counts too, when it is let go: a
 * filling that waits goes on with it.
 */
internal class EndOfCalls {
    private var last: ListMoment? = null
    private var hasMoved = false
    private var hasAsked = false

    /** Told every moment of the list; true at the one to ask for more at. */
    fun asksAt(now: ListMoment): Boolean {
        val before = last
        last = now
        val wasScrolling = before?.isScrolling == true
        if (now.isScrolling && !wasScrolling) {
            hasMoved = false
            hasAsked = false
        }
        if (before == null || !wasScrolling && !now.isScrolling) return false
        val moved = compareValuesBy(now, before, { it.firstRow }, { it.offset })
        if (moved != 0) hasMoved = true
        val isLetGoAtEnd = !now.isScrolling && !hasMoved && now.isPushed
        val asks = !hasAsked && now.hasMoreAtEnd && (moved > 0 || isLetGoAtEnd)
        if (asks) hasAsked = true
        return asks
    }
}
