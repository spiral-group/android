/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Where the next keyboard will reach: the last one seen, only in a window of the same height (not after a rotation or a split). */
class SpiralPostKeyboardMemoryTest {
    @Test
    fun `before any keyboard, two fifths of the window`() {
        assertThat(SpiralPostKeyboardMemory().expected(windowHeight = 2_400)).isEqualTo(960)
    }

    @Test
    fun `the last keyboard seen, in a window of its height only`() {
        val memory = SpiralPostKeyboardMemory()
        memory.seen(height = 883, windowHeight = 2_400)
        assertThat(memory.expected(windowHeight = 2_400)).isEqualTo(883)
        // Turned to landscape: the portrait keyboard says nothing of it
        assertThat(memory.expected(windowHeight = 1_080)).isEqualTo(432)
        memory.seen(height = 600, windowHeight = 1_080)
        assertThat(memory.expected(windowHeight = 1_080)).isEqualTo(600)
        // A closed keyboard is no height
        memory.seen(height = 0, windowHeight = 1_080)
        assertThat(memory.expected(windowHeight = 1_080)).isEqualTo(600)
    }
}
