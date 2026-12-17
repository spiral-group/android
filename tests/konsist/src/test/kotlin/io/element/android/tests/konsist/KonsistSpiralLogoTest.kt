/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/** The start screen and the session's first screen take turns at drawing the logo, unseen. */
class KonsistSpiralLogoTest {
    private val files = Konsist.scopeFromProduction().files

    @Test
    fun `the owners of the logo can draw it in one way only`() {
        val screen = files.single { it.name == "SpiralLogoScreen" }.functions().single { it.name == "SpiralLogoScreen" }
        assertThat(screen.parameters.map { it.name }).containsExactly("modifier")
        val calls = files
            .filter { it.name != "SpiralLogoScreen" }
            .flatMap { file -> Regex("SpiralLogoScreen\\(.*\\)").findAll(file.text).map { file.name to it.value } }
        assertThat(calls).containsExactly(
            "SpiralStartView" to "SpiralLogoScreen(modifier = modifier)",
            "SpiralLogoNode" to "SpiralLogoScreen(modifier = modifier)",
            // The cold start's: the root's splash and the migration check, under the launch's curtain (cold-start-research.md § 4)
            "SpiralSplashNode" to "SpiralLogoScreen(modifier = modifier)",
            "SpiralMigrationGate" to "SpiralLogoScreen()",
        )
    }

    @Test
    fun `the wait for the session's first screen is the logo`() {
        val node = files.single { it.name == "LoggedInFlowNode" }
        assertThat(node.text).contains("NavTarget.Placeholder -> spiralLogoNode(buildContext)")
    }

    @Test
    fun `the owners share one wait`() {
        val screen = files.single { it.name == "SpiralLogoScreen" }
        assertThat(screen.text).contains("DelayedVisibility(duration = rememberRestOfTheWait())")
        val waits = files.filter { it.name != "LogoWait" && it.text.contains("LogoWait(") }
        assertThat(waits.map { it.name }).containsExactly("SpiralLogoScreen")
    }
}
