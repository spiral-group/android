/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.OwnAgents
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.preferences.impl.store.spiral.DefaultSpiralSessionDataStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val MINE = "@assistant-me:server.org"
private const val MY_SECOND = "@assistant-me-2:server.org"

class DataStoreOwnAgentsOfAccountsTest {
    @get:Rule
    val directory = TemporaryFolder()

    /** One run of the app, ended with [block]. */
    private suspend fun process(block: suspend App.() -> Unit) {
        val app = CoroutineScope(Dispatchers.IO + Job())
        val stores = DefaultSpiralSessionDataStores({ directory.root }, app, Dispatchers.IO) { listOf(A_SESSION_ID.value, A_SESSION_ID_2.value) }
        App(app, stores).block()
        app.coroutineContext.job.cancelAndJoin()
    }

    private class App(val scope: CoroutineScope, val stores: DefaultSpiralSessionDataStores) {
        fun session() = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext.job))

        fun ownAgents(account: SessionId, session: CoroutineScope = session()): OwnAgents =
            DataStoreOwnAgentsOfAccounts(stores).of(FakeMatrixClient(sessionId = account, sessionCoroutineScope = session))
    }

    @Test
    fun `they are known after a restart, and a fresh read takes their place`() = runTest {
        process {
            assertThat(ownAgents(A_SESSION_ID).known()).isNull()
            ownAgents(A_SESSION_ID).keep(listOf(MY_SECOND, MINE))
        }
        process {
            assertThat(ownAgents(A_SESSION_ID).known()).containsExactly(MINE, MY_SECOND)
            ownAgents(A_SESSION_ID).keep(listOf(MINE))
        }
        process { assertThat(ownAgents(A_SESSION_ID).known()).containsExactly(MINE) }
    }

    @Test
    fun `a list that was read and is empty isn't one that never was read`() = runTest {
        process { ownAgents(A_SESSION_ID).keep(emptyList()) }
        process { assertThat(ownAgents(A_SESSION_ID).known()).isEmpty() }
    }

    @Test
    fun `another account's are never used`() = runTest {
        process {
            ownAgents(A_SESSION_ID).keep(listOf(MINE))
            assertThat(ownAgents(A_SESSION_ID_2).known()).isNull()
        }
        process {
            assertThat(ownAgents(A_SESSION_ID_2).known()).isNull()
            assertThat(ownAgents(A_SESSION_ID).known()).containsExactly(MINE)
        }
    }

    @Test
    fun `nothing is left after a sign-out, not for the account signed in again either`() = runTest {
        process {
            val session = session()
            val signedIn = ownAgents(A_SESSION_ID, session)
            signedIn.keep(listOf(MINE))
            assertThat(directory.root.walk().filter { it.isFile && MINE in it.readText() }.toList()).hasSize(1)
            session.coroutineContext.job.cancelAndJoin()
            stores.onSessionRemoved(A_SESSION_ID.value)
            assertThat(directory.root.walk().filter { it.isFile && MINE in it.readText() }.toList()).isEmpty()
            // A read that lands after it writes nothing
            signedIn.keep(listOf(MINE))
            assertThat(signedIn.known()).isNull()
            assertThat(ownAgents(A_SESSION_ID).known()).isNull()
        }
        process { assertThat(ownAgents(A_SESSION_ID).known()).isNull() }
    }
}
