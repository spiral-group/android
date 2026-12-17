/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BlueScreensTest {
    private val frames = mutableListOf<() -> Unit>()
    private var restored = 0

    private fun BlueScreens.removeOne() = remove(afterNextFrame = { frames += it }) { restored++ }

    private fun nextFrame() = frames.toList().also { frames.clear() }.forEach { it() }

    @Test
    fun `a blue screen replacing another keeps the light icons, and the theme's come back when the last one goes`() {
        val screens = BlueScreens()
        screens.add()
        // The old screen is disposed before the new one is remembered
        screens.removeOne()
        screens.add()
        nextFrame()
        assertThat(restored).isEqualTo(0)
        screens.removeOne()
        assertThat(restored).isEqualTo(0)
        nextFrame()
        assertThat(restored).isEqualTo(1)
    }

    @Test
    fun `one of two blue screens going restores nothing`() {
        val screens = BlueScreens()
        screens.add()
        screens.add()
        screens.removeOne()
        nextFrame()
        assertThat(frames).isEmpty()
        assertThat(restored).isEqualTo(0)
    }
}
