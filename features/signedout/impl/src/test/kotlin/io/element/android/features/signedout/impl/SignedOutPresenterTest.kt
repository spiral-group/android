/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.signedout.impl

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralaccount.api.PendingAccountDeletions
import io.element.android.features.spiralaccount.test.FakePendingAccountDeletions
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.lambda.lambdaRecorder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class SignedOutPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `present - initial state`() = runTest {
        val aSessionData = aSessionData(
            sessionId = A_SESSION_ID.value,
            userDisplayName = "Alice",
            userAvatarUrl = "avatarUrl",
            userAvatarData = "avatarData",
        )
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData)
        )
        val presenter = createSignedOutPresenter(sessionStore = sessionStore)
        moleculeFlow(RecompositionMode.Immediate) {
            presenter.present()
        }.test {
            val initialState = awaitItem()
            assertThat(initialState.signedOutMatrixUser).isEqualTo(MatrixUser(userId = A_SESSION_ID))
            assertThat(awaitItem().signedOutMatrixUser).isEqualTo(
                MatrixUser(
                    userId = A_SESSION_ID,
                    displayName = "Alice",
                    avatarUrl = "avatarUrl",
                    avatarThumbnail = "avatarData",
                )
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `present - sign in again`() = runTest {
        val aSessionData = aSessionData(
            sessionId = A_SESSION_ID.value,
            userDisplayName = "Alice",
        )
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData)
        )
        val presenter = createSignedOutPresenter(sessionStore = sessionStore)
        moleculeFlow(RecompositionMode.Immediate) {
            presenter.present()
        }.test {
            skipItems(1)
            val initialState = awaitItem()
            assertThat(initialState.signedOutMatrixUser).isEqualTo(MatrixUser(userId = A_SESSION_ID, displayName = "Alice"))
            assertThat(sessionStore.getAllSessions()).isNotEmpty()
            assertThat(sessionStore.numberOfSessions()).isEqualTo(1)
            assertThat(initialState.submitAction).isEqualTo(AsyncAction.Uninitialized)
            initialState.eventSink(SignedOutEvent.Submit)
            val loadingState = awaitItem()
            assertThat(loadingState.submitAction).isEqualTo(AsyncAction.Loading)
            runCurrent()
            assertThat(sessionStore.getAllSessions()).isEmpty()
            assertThat(sessionStore.numberOfSessions()).isEqualTo(0)
            // The removal of the session must not change the rendered data, and the screen stays in the loading state until it is closed
            expectNoEvents()
        }
    }

    @Test
    fun `present - submit while the session is being removed is ignored`() = runTest {
        val removeSessionResult = lambdaRecorder<String, Unit> { }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_SESSION_ID.value)),
            removeSessionResult = removeSessionResult,
        )
        val presenter = createSignedOutPresenter(sessionStore = sessionStore)
        moleculeFlow(RecompositionMode.Immediate) {
            presenter.present()
        }.test {
            val initialState = awaitItem()
            initialState.eventSink(SignedOutEvent.Submit)
            // AGENT-PLATFORM: the session's user and the account deletion's mark (A16-5) may come first, each a state of its own
            var loadingState = awaitItem()
            while (loadingState.submitAction == AsyncAction.Uninitialized) loadingState = awaitItem()
            assertThat(loadingState.submitAction).isEqualTo(AsyncAction.Loading)
            loadingState.eventSink(SignedOutEvent.Submit)
            initialState.eventSink(SignedOutEvent.Submit)
            cancelAndIgnoreRemainingEvents()
        }
        removeSessionResult.assertions().isCalledOnce()
    }
}

// AGENT-PLATFORM: A16-5
class SpiralSignedOutPresenterTest {
    @Test
    fun `a session ended by a deletion this device started says so, and OK clears the mark, then the session`() = runTest {
        val pending = FakePendingAccountDeletions(A_SESSION_ID.value)
        var markAtRemoval: Boolean? = null
        val store = InMemorySessionStore(initialList = listOf(aSessionData(sessionId = A_SESSION_ID.value)))
        // The removal closes the page and its scope: the mark must be gone before it
        val sessionStore = object : SessionStore by store {
            override suspend fun removeSession(sessionId: String) {
                markAtRemoval = pending.isPending(sessionId)
                store.removeSession(sessionId)
            }
        }
        val presenter = createSignedOutPresenter(sessionStore = sessionStore, pendingDeletions = pending)
        moleculeFlow(RecompositionMode.Immediate) {
            presenter.present()
        }.test {
            assertThat(awaitItem().isAccountDeletion).isNull()
            var state = awaitItem()
            while (state.isAccountDeletion == null) state = awaitItem()
            assertThat(state.isAccountDeletion).isTrue()
            state.eventSink(SignedOutEvent.Submit)
            runCurrent()
            assertThat(markAtRemoval).isFalse()
            assertThat(store.getAllSessions()).isEmpty()
            assertThat(pending.pending).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `any other ended session is Element's device removed`() = runTest {
        val presenter = createSignedOutPresenter(
            sessionStore = InMemorySessionStore(initialList = listOf(aSessionData(sessionId = A_SESSION_ID.value))),
            pendingDeletions = FakePendingAccountDeletions("@someone-else:server.org"),
        )
        moleculeFlow(RecompositionMode.Immediate) {
            presenter.present()
        }.test {
            var state = awaitItem()
            while (state.isAccountDeletion == null) state = awaitItem()
            assertThat(state.isAccountDeletion).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a mark that can't be cleared never keeps the person on the page, the session goes anyway`() = runTest {
        val store = InMemorySessionStore(initialList = listOf(aSessionData(sessionId = A_SESSION_ID.value)))
        val presenter = createSignedOutPresenter(
            sessionStore = store,
            pendingDeletions = object : PendingAccountDeletions by FakePendingAccountDeletions(A_SESSION_ID.value) {
                override suspend fun clear(userId: String) = throw IOException("disk full")
            },
        )
        moleculeFlow(RecompositionMode.Immediate) {
            presenter.present()
        }.test {
            var state = awaitItem()
            while (state.isAccountDeletion == null) state = awaitItem()
            state.eventSink(SignedOutEvent.Submit)
            runCurrent()
            assertThat(store.getAllSessions()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a deletion mark that can't be read is the plain signed-out page, not a crash or an endless wait`() = runTest {
        val presenter = createSignedOutPresenter(
            sessionStore = InMemorySessionStore(initialList = listOf(aSessionData(sessionId = A_SESSION_ID.value))),
            pendingDeletions = object : PendingAccountDeletions by FakePendingAccountDeletions() {
                override suspend fun isPending(userId: String): Boolean = throw IOException("disk")
            },
        )
        moleculeFlow(RecompositionMode.Immediate) {
            presenter.present()
        }.test {
            var state = awaitItem()
            while (state.isAccountDeletion == null) state = awaitItem()
            assertThat(state.isAccountDeletion).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }
}

internal fun createSignedOutPresenter(
    sessionId: SessionId = A_SESSION_ID,
    sessionStore: SessionStore = InMemorySessionStore(),
    pendingDeletions: PendingAccountDeletions = FakePendingAccountDeletions(), // AGENT-PLATFORM
): SignedOutPresenter {
    return SignedOutPresenter(
        sessionId = sessionId,
        sessionStore = sessionStore,
        pendingDeletions = pendingDeletions,
    )
}
