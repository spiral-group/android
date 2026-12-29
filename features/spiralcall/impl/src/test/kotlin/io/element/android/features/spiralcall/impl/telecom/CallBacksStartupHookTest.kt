/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.app.Activity
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/** the T3 review: an account signed out in a process that never made the table loses its redials at the next start. */
@RunWith(RobolectricTestRunner::class)
class CallBacksStartupHookTest {
    private val me = SessionId("@me:spiral.md")
    private val gone = SessionId("@gone:spiral.md")
    private val table = FakeCallBackTable().apply {
        calls["1"] = CallBackTarget(me, RoomId("!dm:spiral.md"), CallMedia.AUDIO)
        calls["2"] = CallBackTarget(gone, RoomId("!work:spiral.md"), CallMedia.AUDIO)
    }

    private suspend fun TestScope.start(sessions: SessionStore) {
        CallBacksStartupHook(backgroundScope, sessions, table).onAppStartup(Robolectric.buildActivity(Activity::class.java).get())
        runCurrent()
    }

    @Test
    fun `the start keeps the redials of the accounts still here only`() = runTest {
        start(InMemorySessionStore(listOf(aSessionData(sessionId = me.value))))
        assertThat(table.calls.keys).containsExactly("1")
    }

    @Test
    fun `no account left, no redial left`() = runTest {
        start(InMemorySessionStore(emptyList()))
        assertThat(table.calls).isEmpty()
    }

    @Test
    fun `an account list that can't be read is no sign-out`() = runTest {
        val unreadable = object : SessionStore by InMemorySessionStore(emptyList()) {
            override suspend fun getAllSessions(): List<SessionData> = throw IOException("database")
        }
        start(unreadable)
        assertThat(table.calls.keys).containsExactly("1", "2")
    }
}
