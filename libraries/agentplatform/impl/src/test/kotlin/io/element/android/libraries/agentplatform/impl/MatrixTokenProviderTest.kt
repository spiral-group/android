/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.agentplatform.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MatrixTokenProviderTest {
    private val sessionStore = InMemorySessionStore(listOf(session("old"), aSessionData(sessionId = "@other:spiral.md", accessToken = "theirs")))
    private val asked = mutableListOf<String>()

    @Test
    fun `the token is the account's own, as stored`() = runTest {
        val provider = createTokenProvider()
        assertThat(provider.currentAccessToken()).isEqualTo("old")
        sessionStore.updateData(session("new"))
        assertThat(provider.currentAccessToken()).isEqualTo("new")
        sessionStore.removeSession(A_SESSION_ID.value)
        assertThat(provider.currentAccessToken()).isNull()
        assertThat(asked).isEmpty()
    }

    @Test
    fun `a refused token is answered by the SDK, one refresh at a time with the platform's stream`() = runTest {
        assertThat(createTokenProvider { "refreshed" }.refreshedAccessToken("old")).isEqualTo("refreshed")
        assertThat(asked).containsExactly("old")
    }

    @Test
    fun `no newer token leaves the 401`() = runTest {
        assertThat(createTokenProvider { null }.refreshedAccessToken("old")).isNull()
    }

    @Test
    fun `a client gone with a sign-out gives no token`() = runTest {
        assertThat(createTokenProvider { error("destroyed") }.refreshedAccessToken("old")).isNull()
    }

    @Test
    fun `a refresh that never ends is given up on`() = runTest {
        assertThat(createTokenProvider(scope = backgroundScope) { awaitCancellation() }.refreshedAccessToken("old")).isNull()
        assertThat(currentTime).isEqualTo(30_000)
    }

    @Test
    fun `a refresh outlives a caller that went away`() = runTest {
        val answer = CompletableDeferred<String?>()
        var isAnswered = false
        val provider = createTokenProvider(scope = backgroundScope) {
            answer.await().also { isAnswered = true }
        }
        val caller = launch { provider.refreshedAccessToken("old") }
        runCurrent()
        // The screen that sent the request closes while the SDK refreshes.
        caller.cancel()
        answer.complete("refreshed")
        runCurrent()
        assertThat(isAnswered).isTrue()
    }

    @Test
    fun `there is no newer token after a sign-out`() = runTest {
        val session = CoroutineScope(coroutineContext + Job())
        session.cancel()
        assertThat(createTokenProvider(scope = session) { "refreshed" }.refreshedAccessToken("old")).isNull()
    }

    private fun TestScope.createTokenProvider(scope: CoroutineScope = this, newer: suspend () -> String? = { null }) = MatrixTokenProvider(
        matrixClient = FakeMatrixClient(
            sessionCoroutineScope = scope,
            spiral = FakeSpiralClient(newerAccessTokenResult = { rejected ->
                asked += rejected
                newer()
            }),
        ),
        sessionStore = sessionStore,
    )

    private fun session(token: String) = aSessionData(sessionId = A_SESSION_ID.value, accessToken = token)
}
