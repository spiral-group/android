/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.logout.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.features.logout.api.BeforeSessionSignOut
import io.element.android.features.logout.api.BeforeSignOut
import io.element.android.features.logout.api.around
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class DefaultBeforeSignOutStepsTest {
    @Test
    fun `the steps run together, so the slowest one sets the wait`() = runTest {
        val done = mutableListOf<String>()
        val steps = createSteps(
            setOf(
                BeforeSignOut {
                    delay(1.seconds)
                    done += "presence"
                },
                BeforeSignOut {
                    delay(2.seconds)
                    done += "push"
                },
            )
        )

        steps.runAll()

        assertThat(done).containsExactly("presence", "push")
        assertThat(currentTime).isEqualTo(2_000)
    }

    @Test
    fun `a step that hangs holds the sign-out up for 3 seconds at most, and the others still finish`() = runTest {
        val done = mutableListOf<String>()
        val steps = createSteps(
            setOf(
                BeforeSignOut { awaitCancellation() },
                BeforeSignOut {
                    delay(1.seconds)
                    done += "presence"
                },
            )
        )

        steps.runAll()

        assertThat(currentTime).isEqualTo(3_000)
        assertThat(done).containsExactly("presence")
    }

    @Test
    fun `a step that fails doesn't stop the others or the sign-out`() = runTest {
        val done = mutableListOf<String>()
        val steps = createSteps(
            setOf(
                BeforeSignOut { error("offline") },
                BeforeSignOut {
                    delay(1.seconds)
                    done += "presence"
                },
            )
        )

        steps.runAll()

        assertThat(done).containsExactly("presence")
    }

    @Test
    fun `a refused sign-out tells the steps, a done one doesn't, and the failure goes on`() = runTest {
        var refusals = 0
        val steps = createSteps(
            setOf(
                object : BeforeSignOut {
                    override suspend fun run() = Unit

                    override fun onSignOutRefused() {
                        refusals++
                    }
                },
            )
        )

        steps.around { }
        assertThat(refusals).isEqualTo(0)

        val failure = runCatchingExceptions { steps.around { error("refused") } }.exceptionOrNull()

        assertThat(failure).hasMessageThat().isEqualTo("refused")
        assertThat(refusals).isEqualTo(1)
    }

    @Test
    fun `a sign-out cancelled in the steps' window is told to the steps, as the session stays`() = runTest {
        var refusals = 0
        val steps = createSteps(
            setOf(
                object : BeforeSignOut {
                    override suspend fun run() = awaitCancellation()

                    override fun onSignOutRefused() {
                        refusals++
                    }
                },
            )
        )
        val signOut = launch { steps.around { error("never asked") } }
        runCurrent()

        signOut.cancel()
        runCurrent()

        assertThat(refusals).isEqualTo(1)
    }

    @Test
    fun `no steps, no wait`() = runTest {
        createSteps(emptySet()).runAll()

        assertThat(currentTime).isEqualTo(0)
    }

    @Test
    fun `the steps that need only the client run with the session's, and are told a refusal with its id`() = runTest {
        val client = FakeMatrixClient(sessionId = A_SESSION_ID)
        val ran = mutableListOf<SessionId>()
        val refused = mutableListOf<SessionId>()
        val steps = DefaultBeforeSignOutSteps(
            steps = setOf(BeforeSignOut { delay(1.seconds) }),
            sessionSteps = setOf(
                object : BeforeSessionSignOut {
                    override suspend fun run(matrixClient: MatrixClient) {
                        delay(2.seconds)
                        ran += matrixClient.sessionId
                    }

                    override fun onSignOutRefused(sessionId: SessionId) {
                        refused += sessionId
                    }
                },
            ),
            matrixClient = client,
        )

        runCatchingExceptions { steps.around { error("refused") } }

        assertThat(ran).containsExactly(A_SESSION_ID)
        assertThat(refused).containsExactly(A_SESSION_ID)
        // Together, under the one bound
        assertThat(currentTime).isEqualTo(2_000)
    }

    private fun createSteps(steps: Set<BeforeSignOut>) = DefaultBeforeSignOutSteps(
        steps = steps,
        sessionSteps = emptySet(),
        matrixClient = FakeMatrixClient(),
    )
}
