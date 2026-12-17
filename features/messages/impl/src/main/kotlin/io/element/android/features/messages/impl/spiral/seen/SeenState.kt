/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.seen

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.core.UniqueId

/** Where the room's live timeline opens (W3 § 3.7). */
@Immutable
sealed interface SeenOpening {
    /** No rows yet. */
    data object Undecided : SeenOpening

    /** The first unread lies above the loaded rows: they are loaded first, with the list hidden. */
    data object LoadingRows : SeenOpening

    /** The list is to be placed with this row at its top, then it is settled. */
    data class AtRow(val id: UniqueId) : SeenOpening

    /** Open; receipts may go. */
    data object Settled : SeenOpening

    /** Left before it opened. */
    data object Abandoned : SeenOpening
}

/** What the timeline's screen shows of what has been seen. */
@Immutable
data class SeenState(
    /** The room's live timeline: the others keep upstream's receipts and the SDK's marker. */
    val isTracking: Boolean,
    val opening: SeenOpening,
    /** The loader over the hidden list, 500 ms into loading rows. */
    val isLoaderShown: Boolean,
    /** The dot on the scroll button: something from someone else came in below what is on screen. */
    val hasNewBelow: Boolean,
) {
    /** The list is hidden until it stands where it opens. */
    val isListHidden: Boolean get() = opening is SeenOpening.LoadingRows || opening is SeenOpening.AtRow
}

/** Before anything is known, and for a timeline that has no "New" of Spiral's. */
fun aSeenState(isTracking: Boolean = false) = SeenState(isTracking = isTracking, opening = SeenOpening.Undecided, isLoaderShown = false, hasNewBelow = false)

/**
 * What the person has on screen of the live timeline, when a scroll ends, the rows change or the chat comes back.
 *
 * @property newestRowId the newest row wholly above the list's bottom edge; a fold gives its newest event.
 * @property isMarkerOnScreenOrBelow whether "New" is on screen, or below what is.
 */
@Immutable
data class VisibleRows(
    val newestRowId: UniqueId?,
    val isMarkerOnScreenOrBelow: Boolean,
)
