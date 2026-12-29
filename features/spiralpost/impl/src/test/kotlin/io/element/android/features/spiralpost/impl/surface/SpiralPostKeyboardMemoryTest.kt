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

    @Test
    fun `a keyboard seen in each orientation is kept for each, turned back and forth`() {
        val memory = SpiralPostKeyboardMemory()
        memory.seen(height = 883, windowHeight = 2_400)
        memory.seen(height = 686, windowHeight = 1_080)
        assertThat(memory.expected(windowHeight = 2_400)).isEqualTo(883)
        assertThat(memory.expected(windowHeight = 1_080)).isEqualTo(686)
    }

    @Test
    fun `before any keyboard in a window, at least a phone keyboard's height, which two fifths of a landscape window fall short of`() {
        val memory = SpiralPostKeyboardMemory()
        assertThat(memory.expected(windowHeight = 1_080, atLeast = 630)).isEqualTo(630)
        assertThat(memory.expected(windowHeight = 2_400, atLeast = 630)).isEqualTo(960)
        // What was seen is what counts, even below it
        memory.seen(height = 500, windowHeight = 1_080)
        assertThat(memory.expected(windowHeight = 1_080, atLeast = 630)).isEqualTo(500)
    }

    @Test
    fun `four window heights are kept, the one seen longest ago goes for a fifth, and one seen again is the newest`() {
        val memory = SpiralPostKeyboardMemory()
        listOf(2_400, 1_080, 1_200, 600).forEachIndexed { i, window -> memory.seen(height = 100 + i, windowHeight = window) }
        // Seen again: no longer the oldest
        memory.seen(height = 900, windowHeight = 2_400)
        memory.seen(height = 300, windowHeight = 800)
        assertThat(memory.expected(2_400)).isEqualTo(900)
        assertThat(memory.expected(1_080)).isEqualTo(1_080 * 2 / 5)
        assertThat(memory.expected(1_200)).isEqualTo(102)
        assertThat(memory.expected(600)).isEqualTo(103)
        assertThat(memory.expected(800)).isEqualTo(300)
    }
}
