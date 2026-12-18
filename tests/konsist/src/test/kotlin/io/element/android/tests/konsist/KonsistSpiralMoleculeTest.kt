/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/**
 * A presenter the app runs recomposes on Android's frames (`RecompositionMode.ContextClock` on `AndroidUiDispatcher.Main`, as Element's
 * `Node.launchMolecule`). Settings' presenter in Molecule's Immediate mode left every list of the app stretched after a pull to an end,
 * taking no tap (a Redmi and the emulator with animations on, 2026-12-17). Tests may use Immediate on their own dispatcher.
 */
class KonsistSpiralMoleculeTest {
    @Test
    fun `no presenter of the app recomposes in Molecule's Immediate mode`() {
        val immediate = Konsist.scopeFromProduction().files
            // The test helpers' main sources are tests too
            .filter { !it.path.contains("/tests/testutils/") }
            // Written out, or imported and written as `Immediate`
            .filter { file ->
                file.text.contains("RecompositionMode.Immediate") || file.hasImport { it.name.endsWith("RecompositionMode.Immediate") }
            }
            .map { it.path }
        assertThat(immediate).isEmpty()
    }
}
