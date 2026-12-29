/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

/**
 * Spiral's own notification channels and the group of the calls (AD35). Their importance, sound, vibration and dot are fixed
 * the first time a phone creates them, so an id never changes: a new behaviour would need a new id, which loses what the
 * person chose. Messages, quiet messages and the ring keep upstream's ids.
 */
object SpiralChannels {
    /** Approvals: heads-up, the phone's notification sound. */
    const val APPROVALS = "SPIRAL_APPROVALS_V1"

    /** «Your move» in an interactive post: as Messages. */
    const val YOUR_MOVE = "SPIRAL_YOUR_MOVE_V1"

    /** The feed's activity: silent. */
    const val FEED = "SPIRAL_FEED_V1"

    /** A ring while a call is live (K3): heads-up, no sound, one short vibration. */
    const val CALL_WAITING = "SPIRAL_CALL_WAITING_V1"

    /** The live call's own notification: no sound, but not a silent channel, which Android hides on the lock screen with its Hang up. */
    const val ONGOING_CALL = "SPIRAL_ONGOING_CALL_V1"

    /** Incoming, waiting and ongoing calls, one group in the system settings. */
    const val CALLS_GROUP = "SPIRAL_CALLS"
}
