/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.preferences.impl.store.spiral.DefaultSpiralSessionDataStores
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val NONCE = "Q2xtKImuvMg2MXo6288fS38BAfc7oakLkkhzTCCv2g8"

class DataStorePhoneLinkAccountsTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val sessionStore = InMemorySessionStore(
        initialList = listOf(aSessionData(sessionId = A_SESSION_ID.value), aSessionData(sessionId = A_SESSION_ID_2.value)),
    )

    /** One run of the app, ended with [block]. */
    private suspend fun process(block: suspend (DataStorePhoneLinkAccounts, DefaultSpiralSessionDataStores, CoroutineScope) -> Unit) {
        val app = CoroutineScope(Dispatchers.IO + Job())
        val signedIn: suspend () -> List<String> = { sessionStore.getAllSessions().map { it.userId } }
        val stores = DefaultSpiralSessionDataStores({ directory.root }, app, Dispatchers.IO, signedIn)
        block(DataStorePhoneLinkAccounts(stores, sessionStore), stores, app)
        app.coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun `a new process still knows which of two accounts asked, and only for its newest page`() = runTest {
        process { accounts, _, app ->
            accounts.remember(A_SESSION_ID, "older", app)
            accounts.remember(A_SESSION_ID, "alices", app)
            accounts.remember(A_SESSION_ID_2, NONCE, app)
        }
        process { accounts, _, _ ->
            assertThat(accounts.accountOf(NONCE)).isEqualTo(A_SESSION_ID_2)
            assertThat(accounts.accountOf("alices")).isEqualTo(A_SESSION_ID)
            assertThat(accounts.accountOf("older")).isNull()
            assertThat(accounts.accountOf("")).isNull()
        }
    }

    @Test
    fun `an account that signed out asked for nothing any more, also when its link was looked for before`() = runTest {
        process { accounts, stores, app ->
            val session = CoroutineScope(app.coroutineContext + Job(app.coroutineContext.job))
            accounts.remember(A_SESSION_ID_2, NONCE, session)
            assertThat(accounts.accountOf(NONCE)).isEqualTo(A_SESSION_ID_2)
            session.coroutineContext.job.cancelAndJoin()
            sessionStore.removeSession(A_SESSION_ID_2.value)
            stores.onSessionRemoved(A_SESSION_ID_2.value)
            assertThat(accounts.accountOf(NONCE)).isNull()
            // Signed in again on the same phone: the file is gone, not only the account
            sessionStore.addSession(aSessionData(sessionId = A_SESSION_ID_2.value))
            assertThat(accounts.accountOf(NONCE)).isNull()
        }
    }
}
