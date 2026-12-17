/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

/**
 * A timeline's slots (W9 § 4.6, § 8.3): which are live, parked (warm, with no post) or free, what window each was opened in, and whether
 * its page runs. At most [maxLive] open, live and parked together, at most [MAX_PARKED] parked. Who holds a slot is the registry's.
 */
internal class SpiralPostPool(private val maxLive: Int, private val slots: SpiralPostSlots) {
    private enum class Use { Free, Parked, Live }

    private val use = Array(maxLive) { Use.Free }
    private val visible = BooleanArray(maxLive)

    /** The window each slot was last opened in; none while it is closed. */
    val window = arrayOfNulls<SpiralPostWindow>(maxLive)

    val openSlots: Int get() = use.count { it != Use.Free }
    val liveSlots: Int get() = use.count { it == Use.Live }
    val parkedSlots: Int get() = use.count { it == Use.Parked }

    /** A parked slot first (warm), else a free one. */
    fun acquire(): Int? = (0 until maxLive).firstOrNull { use[it] == Use.Parked } ?: (0 until maxLive).firstOrNull { use[it] == Use.Free }

    fun claim(slot: Int) {
        use[slot] = Use.Live
    }

    fun setVisible(slot: Int, isVisible: Boolean) {
        if (visible[slot] == isVisible) return
        visible[slot] = isVisible
        slots.setVisible(slot, isVisible)
    }

    /** Its post gone: parked, paused, when [mayPark] and there is room for one more; else closed. */
    fun release(slot: Int, mayPark: Boolean) {
        if (mayPark && parkedSlots < MAX_PARKED) {
            use[slot] = Use.Parked
            setVisible(slot, false)
        } else {
            forget(slot)
            slots.close(slot)
        }
    }

    fun closeParked() {
        for (slot in 0 until maxLive) {
            if (use[slot] == Use.Parked) release(slot, mayPark = false)
        }
    }

    /** `:posts` forgot the slot's window (it died): free, with nothing to close. */
    fun forget(slot: Int) {
        use[slot] = Use.Free
        visible[slot] = false
        window[slot] = null
    }

    companion object {
        const val MAX_PARKED = 2
    }
}
