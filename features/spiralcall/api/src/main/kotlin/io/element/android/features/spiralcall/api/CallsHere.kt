/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.api

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId

/** The calls this phone is in, on or held, each under the account that is in it. */
fun interface CallsHere {
    /** Whether [sessionId] is in the call of [roomId] here, so that a start there returns to it or swaps it in, and ends nothing. */
    fun isIn(sessionId: SessionId, roomId: RoomId): Boolean
}
