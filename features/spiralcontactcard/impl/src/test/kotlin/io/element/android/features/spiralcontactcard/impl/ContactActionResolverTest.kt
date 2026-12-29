/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.api.CallData
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ContactActionResolverTest {
    private val me = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val dm = RoomId("!dm:spiral.md")
    private val match = ContactMatch("l1", "key-olena", E164("+380501234567"), olena)
    private val ids = ContactCardIds(ContactCardSecret { ByteArray(32) { 3 } })
    private val sourceId = ids.of(me, olena, match.number)

    private val client = FakeMatrixClient(sessionId = me).apply { givenFindDmResult(Result.success(dm)) }

    private fun TestScope.resolver(
        provider: FakeContactCardProvider = FakeContactCardProvider().apply {
            tapped[1] = TappedRow(CardKind.CALL, sourceId)
            tapped[2] = TappedRow(CardKind.VIDEO, sourceId)
            tapped[3] = TappedRow(CardKind.MESSAGE, sourceId)
        },
        sessions: InMemorySessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true))),
        store: FakeContactMatchStore = FakeContactMatchStore(mapOf(me to listOf(match))),
        clients: FakeMatrixClientProvider = FakeMatrixClientProvider { Result.success(client) },
    ) = ContactActionResolver(provider, ids, sessions, store, clients, SpiralLinks("spiral.md"), testCoroutineDispatchers())

    private val kinds = mapOf(1L to CardKind.CALL, 2L to CardKind.VIDEO, 3L to CardKind.MESSAGE)

    private suspend fun ContactActionResolver.resolve(dataId: Long, kind: CardKind = kinds[dataId] ?: CardKind.CALL) =
        resolve(ContactTap(dataId, kind))

    @Test
    fun `the call row starts an audio call in the direct chat at once`() = runTest {
        assertThat(resolver().resolve(1)).isEqualTo(ContactAction.Call(CallData(me, dm, isAudioCall = true)))
    }

    @Test
    fun `the video row starts a video call`() = runTest {
        assertThat(resolver().resolve(2)).isEqualTo(ContactAction.Call(CallData(me, dm, isAudioCall = false)))
    }

    @Test
    fun `the message row opens the direct chat`() = runTest {
        assertThat(resolver().resolve(3)).isEqualTo(ContactAction.OpenChat(me, dm))
    }

    @Test
    fun `a row that isn't Spiral's, or isn't there, does nothing`() = runTest {
        assertThat(resolver().resolve(99)).isEqualTo(ContactAction.Refused)
    }

    @Test
    fun `a person no longer matched opens the app with a message`() = runTest {
        assertThat(resolver(store = FakeContactMatchStore()).resolve(1)).isEqualTo(ContactAction.NotMatched)
        // Matched again, under another number: not this row's person and number
        val other = match.copy(number = E164("+380441234567"))
        assertThat(resolver(store = FakeContactMatchStore(mapOf(me to listOf(other)))).resolve(1)).isEqualTo(ContactAction.NotMatched)
    }

    @Test
    fun `a row of a signed-out account opens the app to sign in`() = runTest {
        assertThat(resolver(sessions = InMemorySessionStore()).resolve(1)).isEqualTo(ContactAction.SignedOut)
        // Signed out from another device: the session's row stays, its token invalid
        val lost = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = false)))
        assertThat(resolver(sessions = lost).resolve(1)).isEqualTo(ContactAction.SignedOut)
    }

    @Test
    fun `no direct chat with the person opens their profile in Spiral, from each of the three rows`() = runTest {
        client.givenFindDmResult(Result.success(null))
        listOf(1L, 2L, 3L).forEach { assertThat(resolver().resolve(it)).isEqualTo(ContactAction.OpenProfile("spiral:///@olena")) }
    }

    @Test
    fun `no direct chat with a person of another server opens the app with a message`() = runTest {
        val elsewhere = match.copy(userId = UserId("@olena:example.org"))
        val provider = FakeContactCardProvider().apply { tapped[1] = TappedRow(CardKind.CALL, ids.of(me, elsewhere.userId, elsewhere.number)) }
        client.givenFindDmResult(Result.success(null))
        assertThat(resolver(provider, store = FakeContactMatchStore(mapOf(me to listOf(elsewhere)))).resolve(1)).isEqualTo(ContactAction.NoChat(me))
    }

    @Test
    fun `a row whose kind isn't the one tapped is refused`() = runTest {
        // A message row's id sent as a call: the entry for calls must not start one from it, and the other way round
        assertThat(resolver().resolve(3, CardKind.CALL)).isEqualTo(ContactAction.Refused)
        assertThat(resolver().resolve(1, CardKind.MESSAGE)).isEqualTo(ContactAction.Refused)
    }

    @Test
    fun `a failure is never taken for no match or no chat`() = runTest {
        assertThat(resolver(store = FakeContactMatchStore(mapOf(me to listOf(match)), failReads = true)).resolve(1)).isEqualTo(ContactAction.Failed)
        client.givenFindDmResult(Result.failure(IllegalStateException("offline")))
        assertThat(resolver().resolve(1)).isEqualTo(ContactAction.Failed)
        assertThat(resolver(clients = FakeMatrixClientProvider { Result.failure(IllegalStateException("restore")) }).resolve(1))
            .isEqualTo(ContactAction.Failed)
    }
}
