/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralPushSignOutStepTest {
    @Test
    fun `a sign-out ends the session in the registry, a refusal keeps it`() = runTest {
        val ended = mutableListOf<SessionId>()
        val stays = mutableListOf<SessionId>()
        val step = SpiralPushSignOutStep(
            FakeSpiralPushDevices(endSessionResult = { ended += it.sessionId }, sessionStaysResult = { stays += it }),
        )
        step.run(FakeMatrixClient(sessionId = A_SESSION_ID))
        assertThat(ended).containsExactly(A_SESSION_ID)
        assertThat(stays).isEmpty()
        step.onSignOutRefused(A_SESSION_ID)
        assertThat(stays).containsExactly(A_SESSION_ID)
    }
}
