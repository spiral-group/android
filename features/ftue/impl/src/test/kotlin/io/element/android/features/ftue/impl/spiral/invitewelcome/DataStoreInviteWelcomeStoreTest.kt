/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.preferences.impl.store.spiral.DefaultSpiralSessionDataStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The welcome's flags survive a second session graph over the account while the first is alive (an activity made anew, a reopen). */
class DataStoreInviteWelcomeStoreTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val sessionId = SessionId("@alice:spiral.md")
    private val app = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStores by lazy {
        DefaultSpiralSessionDataStores({ directory.root }, app, Dispatchers.IO, signedInUserIds = { listOf(sessionId.value) })
    }

    @After
    fun tearDown() = app.cancel()

    private fun storeOfAGraph(session: CoroutineScope) = DataStoreInviteWelcomeStore(dataStores, FakeMatrixClient(sessionId = sessionId), session)

    private fun aSession() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test
    fun `a second graph's store reads what the first wrote, while the first is alive`() = runBlocking {
        val session = aSession()
        val first = storeOfAGraph(session)
        first.setShown()
        val second = storeOfAGraph(session)
        assertThat(second.flags()).isEqualTo(InviteWelcomeStore.Flags(hasShown = true, hasSettled = false))
        second.setSettled()
        assertThat(first.flags()).isEqualTo(InviteWelcomeStore.Flags(hasShown = true, hasSettled = true))
    }

    @Test
    fun `the flags go with the session`() = runBlocking {
        val old = aSession()
        storeOfAGraph(old).setShown()
        old.cancel()
        dataStores.onSessionRemoved(sessionId.value)
        assertThat(storeOfAGraph(aSession()).flags()).isEqualTo(InviteWelcomeStore.Flags(hasShown = false, hasSettled = false))
    }
}
