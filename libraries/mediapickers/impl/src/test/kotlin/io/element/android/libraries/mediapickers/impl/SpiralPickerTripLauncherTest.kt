/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediapickers.impl

import android.content.ActivityNotFoundException
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.spiral.SpiralPickerTrip
import org.junit.After
import org.junit.Test

class SpiralPickerTripLauncherTest {
    @After
    fun noTrip() = SpiralPickerTrip.end()

    @Test
    fun `launching a picker opens the trip before the picker starts`() {
        val openAtLaunch = mutableListOf<Boolean>()
        val launcher = SpiralPickerTripLauncher<String, Boolean>({ openAtLaunch += SpiralPickerTrip.isOpen }, "default")
        launcher.launch()
        assertThat(openAtLaunch).containsExactly(true)
        assertThat(SpiralPickerTrip.isOpen).isTrue()
    }

    @Test
    fun `a picker no app can answer ends the trip at once`() {
        val launcher = SpiralPickerTripLauncher<String, Boolean>({ throw ActivityNotFoundException() }, "default")
        launcher.launch("custom")
        assertThat(SpiralPickerTrip.isOpen).isFalse()
    }

    @Test
    fun `the picker's answer, a result or a cancel, ends the trip and is passed on`() {
        val answers = mutableListOf<Boolean>()
        val onResult = spiralEndingTrip<Boolean> { answers += it }
        SpiralPickerTrip.begin()
        onResult(false)
        assertThat(SpiralPickerTrip.isOpen).isFalse()
        assertThat(answers).containsExactly(false)
    }
}
