/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.ipc

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** A page's field is its own word: only the part of it inside its slot's window counts. */
class SpiralPostFieldTest {
    @Test
    fun `a field inside the window is kept as it is`() {
        assertThat(SpiralPostField(10, 20, 300, 80).within(764, 431)).isEqualTo(SpiralPostField(10, 20, 300, 80))
    }

    @Test
    fun `a field past the window's edges is cut to them`() {
        assertThat(SpiralPostField(-50, -10, 2_000, 9_000).within(764, 431)).isEqualTo(SpiralPostField(0, 0, 764, 431))
        assertThat(SpiralPostField(Int.MIN_VALUE, 400, Int.MAX_VALUE, Int.MAX_VALUE).within(764, 431)).isEqualTo(SpiralPostField(0, 400, 764, 431))
    }

    @Test
    fun `a field wholly outside, turned inside out or empty, or a window of no size, is none`() {
        assertThat(SpiralPostField(0, -90, 10, -10).within(764, 431)).isNull()
        assertThat(SpiralPostField(800, 0, 900, 10).within(764, 431)).isNull()
        assertThat(SpiralPostField(100, 50, 10, 60).within(764, 431)).isNull()
        assertThat(SpiralPostField(10, 50, 10, 60).within(764, 431)).isNull()
        assertThat(SpiralPostField(0, 0, 10, 10).within(0, 431)).isNull()
    }
}
