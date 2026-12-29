/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/** A person's consent goes out from one place each, so that there is one place to read (ADR-0016). */
class KonsistSpiralApprovalTest {
    @Test
    fun `an approval is decided in one place`() {
        assertThat(filesThatName("DecideRequest")).containsExactly("DefaultApprovalDecisions")
    }

    /** The routes can't be called without their request's type. The client's own modules and its fakes are no uses. */
    private fun filesThatName(request: String): List<String> {
        val name = Regex("""\b$request\b""")
        return Konsist
            .scopeFromProduction()
            .files
            .filterNot { it.path.contains("/libraries/agentplatform/") }
            .filter { name.containsMatchIn(it.text) }
            .map { it.name }
    }
}
