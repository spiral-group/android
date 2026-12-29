/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.spiralcontacts.impl

import android.app.Activity
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContactMatchesStartupHookTest {
    private val match = ContactMatch("id", "key", E164("+380501234567"), UserId("@olena:spiral.md"))
    private val me = SessionId("@me:spiral.md")
    private val gone = SessionId("@gone:spiral.md")
    private val signedOutElsewhere = SessionId("@lost:spiral.md")

    private suspend fun TestScope.start(
        sessions: InMemorySessionStore,
        store: FakeContactMatchStore,
        hook: ContactMatchesStartupHook = ContactMatchesStartupHook(backgroundScope, sessions, store),
    ) {
        hook.onAppStartup(Robolectric.buildActivity(Activity::class.java).get())
        runCurrent()
    }

    @Test
    fun `the activity made again starts no second watcher`() = runTest {
        val store = FakeContactMatchStore(mapOf(me to listOf(match)))
        val sessions = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true)))
        val hook = ContactMatchesStartupHook(backgroundScope, sessions, store)
        // Back, then the app opened again: MainActivity's onCreate runs the hooks once more, in the same process
        start(sessions, store, hook)
        start(sessions, store, hook)
        sessions.updateData(aSessionData(sessionId = me.value, isTokenValid = false))
        runCurrent()
        assertThat(store.cleared).containsExactly(me)
    }

    @Test
    fun `the start keeps the matches of signed-in accounts only`() = runTest {
        val store = FakeContactMatchStore(mapOf(me to listOf(match), gone to listOf(match), signedOutElsewhere to listOf(match)))
        val sessions = InMemorySessionStore(
            listOf(aSessionData(sessionId = me.value, isTokenValid = true), aSessionData(sessionId = signedOutElsewhere.value, isTokenValid = false)),
        )
        start(sessions, store)
        assertThat(store.current(me)).containsExactly(match)
        assertThat(store.current(gone)).isEmpty()
        // Signed out from another device while this phone was off: its row stays until the Signed-out screen, its matches don't
        assertThat(store.current(signedOutElsewhere)).isEmpty()
        assertThat(store.cleared).contains(signedOutElsewhere)
    }

    @Test
    fun `a token refused while the app runs takes the account's matches at once`() = runTest {
        val store = FakeContactMatchStore(mapOf(me to listOf(match)))
        val sessions = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true)))
        start(sessions, store)
        assertThat(store.current(me)).containsExactly(match)
        // RustClientSessionDelegate on a 401: the row stays, its token marked invalid
        sessions.updateData(aSessionData(sessionId = me.value, isTokenValid = false))
        runCurrent()
        assertThat(store.current(me)).isEmpty()
        assertThat(store.cleared).containsExactly(me)
    }
}
