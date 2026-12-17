/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.hash.hash
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.preferences.impl.store.spiral.DefaultSpiralSessionDataStores
import io.element.android.libraries.spiralrules.account.SignInMethods
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A16-5: the account's remembered sign-in methods, one store for every session graph of the process, gone with its session. */
class DataStoreSignInMethodsCacheTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val app = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStores by lazy {
        DefaultSpiralSessionDataStores({ directory.root }, app, Dispatchers.IO, signedInUserIds = { listOf(A_SESSION_ID.value) })
    }

    /** The session: its coroutine scope, which sign-out cancels. */
    private val session = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val methods = SignInMethods(phrase = true, apple = false, isAppleAvailable = true, google = true, isGoogleAvailable = true)

    @After
    fun tearDown() {
        session.cancel()
        app.cancel()
    }

    private fun cacheOfAGraph() = DataStoreSignInMethodsCache(dataStores, FakeMatrixClient(), session)

    private fun file() = directory.root.listFiles()!!.singleOrNull { it.name.endsWith("_sign-in-methods.preferences_pb") }

    @Test
    fun `an unknown Google is kept as unknown, never as not linked`() = runBlocking {
        val cache = cacheOfAGraph()
        val googleUnknown = SignInMethods(phrase = true, apple = false, isAppleAvailable = true)
        cache.write(methods)
        cache.write(googleUnknown)
        assertThat(cache.read()).isEqualTo(googleUnknown)
        assertThat(cache.read()?.google).isNull()
    }

    @Test
    fun `a second graph's cache reads the first's answer while the first is alive`() = runBlocking {
        val first = cacheOfAGraph()
        first.write(methods)
        // An activity made anew, the app reopened from the launcher: a second graph over the account
        val second = cacheOfAGraph()
        assertThat(second.read()).isEqualTo(methods)
        // Its name as it was: nothing moved
        assertThat(file()?.name).isEqualTo("session_${A_SESSION_ID.value.hash().take(16)}_sign-in-methods.preferences_pb")
    }

    @Test
    fun `the cache is gone with the session, and writes nothing after`() = runBlocking {
        val cache = cacheOfAGraph()
        cache.write(methods)
        assertThat(file()).isNotNull()
        dataStores.onSessionRemoved("@someone-else:server.org")
        assertThat(file()).isNotNull()
        // Sign-out: the session's scope ends, then its row is removed
        session.cancel()
        dataStores.onSessionRemoved(A_SESSION_ID.value)
        assertThat(file()).isNull()
        // A write that comes after is dropped: a signed-out account's answer isn't written back
        cache.write(methods)
        assertThat(file()).isNull()
        assertThat(cache.read()).isNull()
    }
}
