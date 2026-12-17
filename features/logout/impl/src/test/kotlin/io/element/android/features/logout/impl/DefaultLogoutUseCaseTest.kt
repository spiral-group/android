/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.logout.impl

import com.google.common.truth.Truth.assertThat // AGENT-PLATFORM
import io.element.android.features.logout.api.BeforeSessionSignOut // AGENT-PLATFORM
import io.element.android.libraries.core.extensions.runCatchingExceptions // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.MatrixClient // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.core.SessionId // AGENT-PLATFORM
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation // AGENT-PLATFORM
import kotlinx.coroutines.launch // AGENT-PLATFORM
import kotlinx.coroutines.test.runCurrent // AGENT-PLATFORM
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultLogoutUseCaseTest {
    @Test
    fun `test logout from one session`() = runTest {
        val logoutLambda1 = lambdaRecorder<Boolean, Boolean, Unit> { _, _ -> }
        val client1 = FakeMatrixClient(A_USER_ID).apply {
            logoutLambda = logoutLambda1
        }
        val sut = DefaultLogoutUseCase(
            sessionStore = InMemorySessionStore(
                initialList = listOf(
                    aSessionData(sessionId = A_USER_ID.value),
                )
            ),
            sessionSteps = emptySet(), // AGENT-PLATFORM
            matrixClientProvider = FakeMatrixClientProvider(
                getClient = { sessionId ->
                    when (sessionId) {
                        A_USER_ID -> Result.success(client1)
                        else -> error("Unexpected sessionId")
                    }
                }
            ),
        )
        sut.logoutAll(ignoreSdkError = true)
        logoutLambda1.assertions().isCalledOnce().with(value(true), value(true))
    }

    @Test
    fun `test logout from several sessions`() = runTest {
        val logoutLambda1 = lambdaRecorder<Boolean, Boolean, Unit> { _, _ -> }
        val logoutLambda2 = lambdaRecorder<Boolean, Boolean, Unit> { _, _ -> }
        val client1 = FakeMatrixClient(A_USER_ID).apply {
            logoutLambda = logoutLambda1
        }
        val client2 = FakeMatrixClient(A_USER_ID_2).apply {
            logoutLambda = logoutLambda2
        }
        val sut = DefaultLogoutUseCase(
            sessionStore = InMemorySessionStore(
                initialList = listOf(
                    aSessionData(sessionId = A_USER_ID.value),
                    aSessionData(sessionId = A_USER_ID_2.value),
                )
            ),
            sessionSteps = emptySet(), // AGENT-PLATFORM
            matrixClientProvider = FakeMatrixClientProvider(
                getClient = { sessionId ->
                    when (sessionId) {
                        A_USER_ID -> Result.success(client1)
                        A_USER_ID_2 -> Result.success(client2)
                        else -> error("Unexpected sessionId")
                    }
                }
            ),
        )
        sut.logoutAll(ignoreSdkError = true)
        logoutLambda1.assertions().isCalledOnce().with(value(true), value(true))
        logoutLambda2.assertions().isCalledOnce().with(value(true), value(true))
    }

    @Test
    fun `test logout session not found is ignored`() = runTest {
        val sut = DefaultLogoutUseCase(
            sessionStore = InMemorySessionStore(
                initialList = listOf(
                    aSessionData(sessionId = A_USER_ID.value),
                )
            ),
            sessionSteps = emptySet(), // AGENT-PLATFORM
            matrixClientProvider = FakeMatrixClientProvider(
                getClient = { sessionId ->
                    when (sessionId) {
                        A_USER_ID -> Result.failure(Exception("Session not found"))
                        else -> error("Unexpected sessionId")
                    }
                }
            ),
        )
        sut.logoutAll(ignoreSdkError = true)
        // No error
    }

    @Test
    fun `test logout no sessions`() = runTest {
        val sut = DefaultLogoutUseCase(
            sessionStore = InMemorySessionStore(
                initialList = emptyList()
            ),
            sessionSteps = emptySet(), // AGENT-PLATFORM
            matrixClientProvider = FakeMatrixClientProvider(
                getClient = { sessionId ->
                    when (sessionId) {
                        else -> error("Unexpected sessionId")
                    }
                }
            ),
        )
        sut.logoutAll(ignoreSdkError = true)
        // No error
    }

    @Test
    fun `the lockout runs each session's steps first, while it can reach its servers`() = runTest {
        // AGENT-PLATFORM: the app PIN's lockout must take the phone off the platform's pushes too (A13 § 5.6)
        val events = mutableListOf<String>()
        val client1 = FakeMatrixClient(A_USER_ID).apply { logoutLambda = { _, _ -> events += "logout ${A_USER_ID.value}" } }
        val client2 = FakeMatrixClient(A_USER_ID_2).apply { logoutLambda = { _, _ -> events += "logout ${A_USER_ID_2.value}" } }
        val sut = DefaultLogoutUseCase(
            sessionStore = InMemorySessionStore(
                initialList = listOf(aSessionData(sessionId = A_USER_ID.value), aSessionData(sessionId = A_USER_ID_2.value))
            ),
            sessionSteps = setOf(
                object : BeforeSessionSignOut {
                    override suspend fun run(matrixClient: MatrixClient) {
                        events += "push off ${matrixClient.sessionId.value}"
                    }
                },
            ),
            matrixClientProvider = FakeMatrixClientProvider(
                getClient = { sessionId -> Result.success(if (sessionId == A_USER_ID) client1 else client2) }
            ),
        )
        sut.logoutAll(ignoreSdkError = true)
        assertThat(events).containsExactly(
            "push off ${A_USER_ID.value}",
            "logout ${A_USER_ID.value}",
            "push off ${A_USER_ID_2.value}",
            "logout ${A_USER_ID_2.value}",
        ).inOrder()
    }

    @Test
    fun `a sign-out that fails tells the steps the session stays`() = runTest {
        // AGENT-PLATFORM: A13 § 5.6
        val refused = mutableListOf<SessionId>()
        val client = FakeMatrixClient(A_USER_ID).apply { logoutLambda = { _, _ -> error("refused") } }
        val sut = DefaultLogoutUseCase(
            sessionStore = InMemorySessionStore(initialList = listOf(aSessionData(sessionId = A_USER_ID.value))),
            sessionSteps = setOf(
                object : BeforeSessionSignOut {
                    override suspend fun run(matrixClient: MatrixClient) = Unit

                    override fun onSignOutRefused(sessionId: SessionId) {
                        refused += sessionId
                    }
                },
            ),
            matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(client) }),
        )
        val failure = runCatchingExceptions { sut.logoutAll(ignoreSdkError = false) }.exceptionOrNull()
        assertThat(failure).hasMessageThat().isEqualTo("refused")
        assertThat(refused).containsExactly(A_USER_ID)
    }

    @Test
    fun `a lockout cancelled during the steps tells them the session stays`() = runTest {
        // AGENT-PLATFORM: A13 § 5.6, the PIN screen's scope may go while the steps run
        val refused = mutableListOf<SessionId>()
        val client = FakeMatrixClient(A_USER_ID).apply { logoutLambda = { _, _ -> error("never asked") } }
        val sut = DefaultLogoutUseCase(
            sessionStore = InMemorySessionStore(initialList = listOf(aSessionData(sessionId = A_USER_ID.value))),
            sessionSteps = setOf(
                object : BeforeSessionSignOut {
                    override suspend fun run(matrixClient: MatrixClient) = awaitCancellation()

                    override fun onSignOutRefused(sessionId: SessionId) {
                        refused += sessionId
                    }
                },
            ),
            matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(client) }),
        )
        val lockout = launch { sut.logoutAll(ignoreSdkError = true) }
        runCurrent()
        lockout.cancel()
        runCurrent()
        assertThat(refused).containsExactly(A_USER_ID)
    }
}
