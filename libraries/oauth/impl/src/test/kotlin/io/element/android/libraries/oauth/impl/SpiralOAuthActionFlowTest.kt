/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.oauth.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.api.OAuthRequest
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralOAuthActionFlowTest {
    private val success = OAuthAction.Success("md.spiral.dev:/?code=a&state=b")
    private val request = RecordingRequest()

    @Test
    fun `a callback that a request waits for is there for the login screen, until it is reset`() = runTest {
        request.isWaiting = true
        val sut = createFlow()
        listOf(success, OAuthAction.GoBack()).forEach { action ->
            sut.post(action)
            assertThat(sut.current()).isEqualTo(action)
            sut.reset()
            assertThat(sut.current()).isNull()
        }
        assertThat(request.strayCallbacks).isEqualTo(0)
    }

    @Test
    fun `a callback that answers nothing is told of, and the login screen never has it`() = runTest {
        val sut = createFlow()
        sut.post(success)
        assertThat(request.strayCallbacks).isEqualTo(1)
        request.isWaiting = true
        assertThat(sut.current()).isNull()
    }

    @Test
    fun `nothing is left of a callback that comes while somebody is signed in`() = runTest {
        val store = InMemorySessionStore(initialList = listOf(aSessionData()))
        val sut = createFlow(store)
        sut.post(success)
        store.removeSession(aSessionData().userId)
        assertThat(sut.current()).isNull()
        assertThat(request.strayCallbacks).isEqualTo(0)
    }

    @Test
    fun `when the sessions can't be read nobody is taken for signed out`() = runTest {
        val store = object : SessionStore by InMemorySessionStore() {
            override suspend fun numberOfSessions(): Int = error("Not readable")
        }
        val sut = createFlow(store)
        sut.post(success)
        assertThat(sut.current()).isNull()
        assertThat(request.strayCallbacks).isEqualTo(0)
    }

    @Test
    fun `a refusal that answers nothing is nothing`() = runTest {
        val sut = createFlow()
        sut.post(OAuthAction.GoBack())
        sut.post(OAuthAction.GoBack(toUnblock = true))
        assertThat(sut.current()).isNull()
        assertThat(request.strayCallbacks).isEqualTo(0)
    }

    private fun createFlow(sessionStore: SessionStore = InMemorySessionStore()) = SpiralOAuthActionFlow(
        request = request,
        sessionStore = sessionStore,
        coroutineScope = CoroutineScope(Dispatchers.Unconfined),
    )

    /** What a login screen that opens now would have. */
    private suspend fun SpiralOAuthActionFlow.current(): OAuthAction? = flow { collect { emit(it) } }.first()
}

private class RecordingRequest : OAuthRequest {
    override var isWaiting = false
    var strayCallbacks = 0
        private set

    override fun onStrayCallback() {
        strayCallbacks++
    }
}
