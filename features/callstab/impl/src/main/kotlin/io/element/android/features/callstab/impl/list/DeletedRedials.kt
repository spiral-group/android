/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import io.element.android.features.spiralcall.api.CallRedials
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory

/** A call deleted from the history, here or on another device, can't be made again from the system's call log either. */
class DeletedRedials(
    private val sessionId: SessionId,
    private val history: SpiralCallHistory,
    private val redials: CallRedials,
) {
    suspend fun forget() {
        val kept = redials.callsOf(sessionId)
        if (kept.isEmpty()) return
        val deleted = history.deletedAmong(kept)
        if (deleted.isNotEmpty()) redials.forget(sessionId, deleted.toSet())
    }
}
