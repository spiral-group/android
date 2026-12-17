/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.core.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SpiralPickerTripTest {
    private var now = 1_000_000L

    @Before
    fun clock() {
        SpiralPickerTrip.clock = { now }
    }

    @After
    fun noTrip() {
        SpiralPickerTrip.end()
        SpiralPickerTrip.clock = { System.nanoTime() / 1_000_000 }
    }

    @Test
    fun `the cap is the operator's minute`() {
        assertThat(SpiralPickerTrip.LIMIT).isEqualTo(1.minutes)
    }

    @Test
    fun `without a picker trip the lock keeps Element's grace period`() {
        assertThat(SpiralPickerTrip.isOpen).isFalse()
        assertThat(SpiralPickerTrip.gracePeriod(Duration.ZERO)).isEqualTo(Duration.ZERO)
    }

    @Test
    fun `the launch's own trip waits up to the limit, and its end takes that back`() {
        SpiralPickerTrip.begin()
        now += 1_500
        assertThat(SpiralPickerTrip.gracePeriod(Duration.ZERO)).isEqualTo(SpiralPickerTrip.LIMIT)
        SpiralPickerTrip.end()
        assertThat(SpiralPickerTrip.gracePeriod(Duration.ZERO)).isEqualTo(Duration.ZERO)
    }

    @Test
    fun `a trip to the background later than the launch's window is a leave, though the picker is still open`() {
        SpiralPickerTrip.begin()
        now += (SpiralPickerTrip.LAUNCH_WINDOW + 1.seconds).inWholeMilliseconds
        assertThat(SpiralPickerTrip.isOpen).isTrue()
        assertThat(SpiralPickerTrip.gracePeriod(Duration.ZERO)).isEqualTo(Duration.ZERO)
    }
}
