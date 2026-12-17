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

    @Test
    fun `a verification is confirmed in one place`() {
        assertThat(filesThatName("ConfirmRequest")).containsExactly("DefaultVerificationRepository")
    }

    /**
     * The app decides a verification through the session's one decider, which sends each once (W5 § 6). Every production file that calls
     * a `confirm` or `reject` is listed, whatever it names: a new one fails here until someone checks it isn't a second way to decide.
     * Element's link-a-new-device code has its own two.
     */
    @Test
    fun `a verification is confirmed or rejected from one place in the app`() {
        val decision = Regex("""\.(confirm|reject)\(""")
        val callers = Konsist
            .scopeFromProduction()
            .files
            .filterNot { it.path.contains("/libraries/agentplatform/") }
            .filter { decision.containsMatchIn(it.text) }
            .map { it.name }
        assertThat(callers).containsExactly(
            "VerificationDecider",
            "DefaultVerificationRepository",
            "LinkNewDeviceFlowNode",
            "RustContinuationMessageSender",
        )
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
