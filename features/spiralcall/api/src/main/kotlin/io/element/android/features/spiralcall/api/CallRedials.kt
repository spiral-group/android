/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.api

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery

/**
 * What the app keeps so that a call can be made again from the system's call log. A call deleted from the history is forgotten here too; its
 * row in the system's log is the system's, and says so when it is tapped.
 */
interface CallRedials {
    /** The calls of [sessionId] something is kept of, those whose ring is known. */
    suspend fun callsOf(sessionId: SessionId): List<SpiralCallQuery>

    suspend fun forget(sessionId: SessionId, callIds: Set<EventId>)
}
