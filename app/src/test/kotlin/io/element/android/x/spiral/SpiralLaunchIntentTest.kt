/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpiralLaunchIntentTest {
    @Test
    fun `the intent of a launch is routed once`() {
        val launchIntent = SpiralLaunchIntent(isRecreated = false)
        assertThat(launchIntent.consume()).isTrue()
        assertThat(launchIntent.consume()).isFalse()
    }

    @Test
    fun `a recreated activity does not route its launch again`() {
        assertThat(SpiralLaunchIntent(isRecreated = true).consume()).isFalse()
    }

    @Test
    fun `an intent that comes to a recreated activity before its first screen is routed once`() {
        val launchIntent = SpiralLaunchIntent(isRecreated = true)
        launchIntent.onNewIntent()
        assertThat(launchIntent.consume()).isTrue()
        assertThat(launchIntent.consume()).isFalse()
    }
}
