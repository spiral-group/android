/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.room

import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.Job
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What leaving a room's screen still has to send through the room: its receipts (W3 § 3.3), and a share sent into it. The flow that
 * closes the room destroys it, live timeline included, in the same teardown as the screen's, so a receipt sent through the timeline
 * at that moment would be lost.
 */
interface RoomLeaveWork {
    /**
     * [work] is to finish before [room] is destroyed, waited for at most [timeLimit]: this instance, as two flows of one room each have
     * their own. A receipt takes a moment; a share sent into the open chat borrows its room and may upload a large file.
     */
    fun register(room: JoinedRoom, work: Job, timeLimit: Duration = RECEIPTS_TIME_LIMIT)

    /** Destroys [room] once the work registered for it has finished, or once each work's time limit has passed. */
    fun destroyAfterWork(room: JoinedRoom)

    /** The session [sessionId] ended (signed out, its cache cleared): its rooms still waiting for their work are destroyed now. */
    fun destroyNow(sessionId: SessionId)

    companion object {
        /** How long a room waits for its receipts at most. */
        val RECEIPTS_TIME_LIMIT: Duration = 5.seconds
    }
}
