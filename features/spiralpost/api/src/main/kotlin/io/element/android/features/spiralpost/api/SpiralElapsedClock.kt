/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

/**
 * The clock a post's touches are stamped with: `SystemClock.elapsedRealtime()`, monotonic, counting deep sleep. Every time handed to the
 * crate's touches and refusal asks is this clock in seconds; a guard between two taps reads it too, never the wall clock. A seam for tests.
 */
fun interface SpiralElapsedClock {
    fun millis(): Long
}

/** [SpiralElapsedClock.millis] in seconds, as the crate takes it. */
fun SpiralElapsedClock.seconds(): Double = millis() / 1000.0
