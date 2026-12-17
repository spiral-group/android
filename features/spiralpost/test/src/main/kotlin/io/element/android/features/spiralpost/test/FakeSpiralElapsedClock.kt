/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.test

import io.element.android.features.spiralpost.api.SpiralElapsedClock

/** The touches' clock, at [now] milliseconds since boot. */
class FakeSpiralElapsedClock(var now: Long = 0) : SpiralElapsedClock {
    override fun millis(): Long = now
}
