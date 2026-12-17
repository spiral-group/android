/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.coroutines.flow.Flow

/** What a room's posts tell the person, once each, for the timeline on show to tell (a toast). One per room. */
interface SpiralPostNotices {
    /** Each notice as it happens; one nobody collects is dropped. */
    val notices: Flow<SpiralPostNotice>
}

sealed interface SpiralPostNotice {
    /**
     * The person's own move in [postEventId] lost its place to someone else's and wasn't sent again (W9 `own_write`, `refused`; the
     * operator 2026-12-06, «Повтор, інакше підказка»): it didn't count.
     */
    data class MoveDidNotCount(val postEventId: EventId) : SpiralPostNotice
}
