/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * Where an incoming ring stands, as the SDK reads it from the room's stored state (`Room::spiral_ring_state`). Rust decides it for
 * both apps; an app adds no rule of its own on top.
 */
enum class SpiralRingState {
    /** The room has a live call: keep ringing. */
    LIVE,

    /** The caller left the call or the room at or after the ring, and no call is left: stop ringing. */
    ENDED,

    /** Nothing says the caller left since the ring: the call's state hasn't reached this device yet. Keep ringing. */
    NOT_SYNCED_YET,
}

/** A ring as the SDK's ring state reads it: who rang, the server time of their `m.rtc.notification` in ms, and its event id. */
data class SpiralRtcRing(val callerId: UserId, val timestamp: Long, val eventId: EventId)
