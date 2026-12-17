/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Which way the cold start's logo leaves, and when (cold-start-research.md § 4). */
class LaunchHandOffTest {
    @Test
    fun `the logo stays while a logo screen or a screen not ready yet holds it`() {
        assertThat(chooseLaunchHandOff(holders = 1, isContentReady = false, hasTarget = false, isReducedMotion = false)).isNull()
        assertThat(chooseLaunchHandOff(holders = 3, isContentReady = false, hasTarget = false, isReducedMotion = true)).isNull()
    }

    @Test
    fun `the chats being there fade the logo away, even while a logo screen still fades out beneath`() {
        assertThat(chooseLaunchHandOff(holders = 2, isContentReady = true, hasTarget = false, isReducedMotion = false))
            .isEqualTo(LaunchHandOff.FadeAway)
    }

    @Test
    fun `the start screen's tile being placed moves the logo into it`() {
        assertThat(chooseLaunchHandOff(holders = 1, isContentReady = false, hasTarget = true, isReducedMotion = false))
            .isEqualTo(LaunchHandOff.MoveIntoTarget)
    }

    @Test
    fun `any other screen, with no logo beneath any more, fades it away too`() {
        assertThat(chooseLaunchHandOff(holders = 0, isContentReady = false, hasTarget = false, isReducedMotion = false))
            .isEqualTo(LaunchHandOff.FadeAway)
    }

    @Test
    fun `with the system's animations removed it only crossfades, never moves or scales`() {
        for ((beneath, ready, target) in listOf(Triple(0, false, false), Triple(1, true, false), Triple(1, false, true), Triple(0, true, true))) {
            assertThat(chooseLaunchHandOff(holders = beneath, isContentReady = ready, hasTarget = target, isReducedMotion = true))
                .isEqualTo(LaunchHandOff.Crossfade)
        }
    }
}
