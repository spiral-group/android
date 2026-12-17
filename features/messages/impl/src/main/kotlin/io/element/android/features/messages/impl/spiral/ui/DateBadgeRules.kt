/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

/** When the floating date shows (W3 § 16): only for the person's own scroll, and hidden only at the very end of the live timeline. */
internal object DateBadgeRules {
    /** The list stands at its very end: the newest row's top in place. Within three rows of it the date still shows. */
    fun isAtTheEnd(firstVisibleItemIndex: Int, firstVisibleItemScrollOffset: Int, isLive: Boolean): Boolean =
        isLive && firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0

    /** A scroll the timeline makes itself (opening, following the end, a jump) shows no date. */
    fun showsFor(isTimelinesOwnScroll: Boolean): Boolean = !isTimelinesOwnScroll
}
