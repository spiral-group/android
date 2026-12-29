/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.impl

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import io.element.android.features.links.api.InviteLookupService
import io.element.android.libraries.oauth.api.OAuthRequest
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spirallinks.InviteLookup
import io.element.android.libraries.spirallinks.PendingInvite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test

/** W2 § 4.1, row by row. */
class DefaultPendingInviteStoreTest {
    // Real threads, as DataStore's: the waits below are in real time
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private val alice = InviteLookup.Valid(InviteLookup.Inviter("Alice", "@alice:spiral.md"))

    /** Answers each token's lookup when the test says so. [stubborn]: an answer on its way can't be cancelled, as a blocking request can't. */
    private class Lookups(private val stubborn: Boolean = false) : InviteLookupService {
        // The store asks from its own threads
        val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        private val answers = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<InviteLookup>>()

        private fun of(token: String) = answers.computeIfAbsent(token) { CompletableDeferred() }

        fun answer(token: String, lookup: InviteLookup) = of(token).complete(lookup)

        val answered: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

        private val askedGates = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Unit>>()

        /** Completes once the store has asked about [token]: a gate, not a poll. */
        fun asked(token: String): CompletableDeferred<Unit> = askedGates.computeIfAbsent(token) { CompletableDeferred() }

        override suspend fun lookup(token: String): InviteLookup {
            asked += token
            asked(token).complete(Unit)
            val answer = if (stubborn) withContext(NonCancellable) { of(token).await() } else of(token).await()
            answered += token
            return answer
        }
    }

    @Test
    fun `the bare token is stored before the server answers`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
        lookups.awaitAsked(1)
        assertThat(lookups.asked).containsExactly("T1234")
    }

    @Test
    fun `a valid answer names the inviter`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        lookups.answer("T1234", alice)
        assertThat(store.awaitInvite { it?.inviterUserId != null }).isEqualTo(PendingInvite("T1234", "Alice", "@alice:spiral.md"))
    }

    @Test
    fun `a campaign's link is valid without an inviter`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("TESTFLIGHT")
        lookups.answer("TESTFLIGHT", InviteLookup.Valid(inviter = null))
        store.awaitAnswerWritten()
        assertThat(store.pending.first()).isEqualTo(PendingInvite("TESTFLIGHT"))
    }

    @Test
    fun `the same token again keeps the inviter`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        lookups.answer("T1234", alice)
        store.awaitInvite { it?.inviterUserId != null }
        store.open("T1234")
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234", "Alice", "@alice:spiral.md"))
    }

    // Operator, 2026-11-27: ask before replacing

    @Test
    fun `another token while one is stored is only offered, with who invites`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        lookups.answer("T1234", alice)
        store.awaitInvite { it?.inviterUserId != null }
        assertThat(store.open("T5678")).isTrue()
        lookups.answer("T5678", InviteLookup.Valid(InviteLookup.Inviter("Bob", "@bob:spiral.md")))
        store.awaitOfferAnswered()
        assertThat(store.offered.value).isEqualTo(PendingInvite("T5678", "Bob", "@bob:spiral.md"))
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234", "Alice", "@alice:spiral.md"))
    }

    @Test
    fun `a replacement refused keeps what was stored`() = runTest {
        val store = createStore(Lookups())
        store.open("T1234")
        store.open("T5678")
        store.declineOffer()
        assertThat(store.offered.value).isNull()
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
    }

    @Test
    fun `a replacement accepted is stored, and a late answer about the former changes nothing`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        store.open("T5678")
        lookups.answer("T5678", InviteLookup.Valid(InviteLookup.Inviter("Bob", "@bob:spiral.md")))
        store.awaitOfferAnswered()
        store.acceptOffer()
        lookups.answer("T1234", alice)
        store.awaitAnswerWritten()
        assertThat(store.offered.value).isNull()
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T5678", "Bob", "@bob:spiral.md"))
    }

    @Test
    fun `a dead invitation is not offered`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        store.open("T5678")
        lookups.answer("T5678", InviteLookup.Dead.UsedUp)
        store.awaitOfferAnswered()
        assertThat(store.offered.value).isNull()
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
        // What can be used stands there: the other one needs no words
        assertThat(store.dead.value).isNull()
    }

    @Test
    fun `while a sign-in page is open, even a first invitation waits for the person`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups, request = Request(isWaiting = true))
        store.open("T1234")
        lookups.answer("T1234", InviteLookup.Failed)
        store.awaitOfferAnswered()
        assertThat(store.offered.value).isEqualTo(PendingInvite("T1234"))
        assertThat(store.pending.first()).isNull()
        store.acceptOffer()
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
    }

    @Test
    fun `a sign-in that was only tapped, its page not open yet, is in progress too`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups, request = Request(isInProgress = true))
        store.open("T1234")
        lookups.answer("T1234", InviteLookup.Valid(inviter = null))
        store.awaitOfferAnswered()
        assertThat(store.pending.first()).isNull()
        assertThat(store.offered.value).isEqualTo(PendingInvite("T1234"))
    }

    @Test
    fun `the question is asked only once the server answered, and a dead link leaves the one on screen`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        store.open("T5678")
        assertThat(store.offered.value).isNull()
        lookups.answer("T5678", InviteLookup.Valid(InviteLookup.Inviter("Bob", "@bob:spiral.md")))
        store.awaitOfferAnswered()
        store.open("DEAD1")
        lookups.answer("DEAD1", InviteLookup.Dead.UsedUp)
        store.awaitOfferAnswered()
        assertThat(store.offered.value).isEqualTo(PendingInvite("T5678", "Bob", "@bob:spiral.md"))
    }

    @Test
    fun `an answer that comes after a session started publishes no offer`() = runTest {
        val lookups = Lookups(stubborn = true)
        val sessionStore = InMemorySessionStore()
        val store = createStore(lookups, sessionStore)
        store.open("T1234")
        store.open("T5678")
        lookups.awaitAsked(2)
        sessionStore.addSession(aSessionData(isTokenValid = true))
        store.awaitInvite { it == null }
        lookups.answer("T5678", InviteLookup.Valid(InviteLookup.Inviter("Bob", "@bob:spiral.md")))
        lookups.awaitAnswered("T5678")
        withContext(Dispatchers.Default) { delay(200) }
        assertThat(store.offered.value).isNull()
    }

    @Test
    fun `an answer that comes after a newer link leaves the newer offer`() = runTest {
        val lookups = Lookups(stubborn = true)
        val store = createStore(lookups)
        store.open("T1234")
        store.open("T5678")
        // The older answer must be on its way before the newer link comes, or there is no late answer to test.
        lookups.asked("T5678").await()
        store.open("T9999")
        lookups.answer("T9999", InviteLookup.Valid(InviteLookup.Inviter("Carol", "@carol:spiral.md")))
        store.awaitOfferAnswered()
        lookups.answer("T5678", InviteLookup.Valid(InviteLookup.Inviter("Bob", "@bob:spiral.md")))
        // The withdrawn lookup has ended: whatever it would write, it has.
        store.awaitEveryOfferLookup()
        assertThat(lookups.answered).contains("T5678")
        assertThat(store.offered.value).isEqualTo(PendingInvite("T9999", "Carol", "@carol:spiral.md"))
    }

    @Test
    fun `signed in, nothing is stored or offered`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups, InMemorySessionStore(listOf(aSessionData(isTokenValid = true))))
        assertThat(store.open("T1234")).isFalse()
        assertThat(store.pending.first()).isNull()
        assertThat(store.offered.value).isNull()
        assertThat(lookups.asked).isEmpty()
    }

    @Test
    fun `a sign-out forgets an invitation written meanwhile`() = runTest {
        val session = aSessionData(isTokenValid = true)
        val sessionStore = InMemorySessionStore(listOf(session))
        val factory = SharedFileFactory()
        val store = createStore(Lookups(), sessionStore, factory = factory)
        // The session's start has cleared the store; a write that raced it is what a sign-out must not leave behind
        withContext(Dispatchers.Default) { delay(200) }
        factory.create("").edit { it[stringPreferencesKey("pendingInvite")] = encode(PendingInvite("T1234")) }
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
        sessionStore.removeSession(session.userId)
        assertThat(store.awaitInvite { it == null }).isNull()
    }

    @Test
    fun `a dead invitation is forgotten`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        lookups.answer("T1234", InviteLookup.Dead.UsedUp)
        assertThat(store.awaitInvite { it == null }).isNull()
    }

    // Operator, 2026-12-23: a dead invitation opened as a link says so

    @Test
    fun `a dead invitation says why, and rides on no sign-up`() = runTest {
        for (why in InviteLookup.Dead.entries) {
            val lookups = Lookups()
            val store = createStore(lookups, factory = SharedFileFactory())
            store.open("T1234")
            assertThat(store.dead.value).isNull()
            lookups.answer("T1234", why)
            store.awaitInvite { it == null }
            assertThat(store.dead.value).isEqualTo(why)
        }
    }

    @Test
    fun `an invitation that couldn't be checked is never called dead`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        lookups.answer("T1234", InviteLookup.Failed)
        store.awaitAnswerWritten()
        assertThat(store.dead.value).isNull()
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
    }

    @Test
    fun `another link takes the words' place, and the same one again leaves them standing`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("DEAD1")
        lookups.answer("DEAD1", InviteLookup.Dead.UsedUp)
        store.awaitInvite { it == null }
        store.open("DEAD1")
        store.awaitAnswerWritten()
        assertThat(lookups.asked).containsExactly("DEAD1", "DEAD1")
        assertThat(store.dead.value).isEqualTo(InviteLookup.Dead.UsedUp)
        assertThat(store.pending.first()).isNull()
        store.open("T1234")
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
        assertThat(store.dead.value).isNull()
    }

    @Test
    fun `the same link again, usable meanwhile, is an invitation once more`() = runTest {
        var answer: InviteLookup = InviteLookup.Dead.Unknown
        val store = createStore(InviteLookupService { answer })
        store.open("T1234")
        store.awaitInvite { it == null }
        assertThat(store.dead.value).isEqualTo(InviteLookup.Dead.Unknown)
        // No answer says nothing new
        answer = InviteLookup.Failed
        store.open("T1234")
        store.awaitAnswerWritten()
        assertThat(store.dead.value).isEqualTo(InviteLookup.Dead.Unknown)
        assertThat(store.pending.first()).isNull()
        answer = alice
        store.open("T1234")
        store.awaitAnswerWritten()
        assertThat(store.dead.value).isNull()
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234", "Alice", "@alice:spiral.md"))
    }

    @Test
    fun `a dead link opened over a sign-in page, with no other invitation, says so too`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups, request = Request(isWaiting = true))
        store.open("T1234")
        lookups.answer("T1234", InviteLookup.Dead.Expired)
        store.awaitOfferAnswered()
        assertThat(store.offered.value).isNull()
        assertThat(store.dead.value).isEqualTo(InviteLookup.Dead.Expired)
    }

    @Test
    fun `an invitation that died since the last launch says so`() = runTest {
        val factory = SharedFileFactory()
        createStore(Lookups(), factory = factory).open("T1234")
        val lookups = Lookups()
        val store = createStore(lookups, factory = factory)
        lookups.answer("T1234", InviteLookup.Dead.Expired)
        store.awaitInvite { it == null }
        assertThat(store.dead.value).isEqualTo(InviteLookup.Dead.Expired)
    }

    @Test
    fun `the same link again, usable once a sign-in was begun, is only offered`() = runTest {
        var answer: InviteLookup = InviteLookup.Dead.UsedUp
        val gate = CompletableDeferred<Unit>()
        val request = Request()
        val store = createStore(
            InviteLookupService {
                if (answer is InviteLookup.Valid) gate.await()
                answer
            },
            request = request,
        )
        store.open("T1234")
        store.awaitInvite { it == null }
        answer = alice
        store.open("T1234")
        request.isInProgress = true
        gate.complete(Unit)
        store.awaitAnswerWritten()
        assertThat(store.pending.first()).isNull()
        assertThat(store.offered.value).isEqualTo(PendingInvite("T1234", "Alice", "@alice:spiral.md"))
        store.acceptOffer()
        assertThat(store.pending.first()?.token).isEqualTo("T1234")
        assertThat(store.dead.value).isNull()
    }

    @Test
    fun `a late answer about the dead link leaves the one opened after it`() = runTest {
        val late = Lookups(stubborn = true)
        var isFirst = true
        val store = createStore(
            InviteLookupService { token ->
                if (isFirst) InviteLookup.Dead.UsedUp.also { isFirst = false } else late.lookup(token)
            }
        )
        store.open("DEAD1")
        store.awaitInvite { it == null }
        store.open("DEAD1")
        late.asked("DEAD1").await()
        store.open("T1234")
        late.answer("DEAD1", alice)
        late.awaitAnswered("DEAD1")
        withContext(Dispatchers.Default) { delay(200) }
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
        assertThat(store.dead.value).isNull()
    }

    @Test
    fun `a dead answer that comes after a session started says nothing`() = runTest {
        val lookups = Lookups(stubborn = true)
        val sessionStore = InMemorySessionStore()
        val store = createStore(lookups, sessionStore, request = Request(isWaiting = true))
        store.open("T1234")
        lookups.asked("T1234").await()
        sessionStore.addSession(aSessionData(isTokenValid = true))
        withContext(Dispatchers.Default) { delay(200) }
        lookups.answer("T1234", InviteLookup.Dead.UsedUp)
        store.awaitEveryOfferLookup()
        assertThat(store.dead.value).isNull()
    }

    @Test
    fun `a session that starts forgets the words`() = runTest {
        val lookups = Lookups()
        val sessionStore = InMemorySessionStore()
        val store = createStore(lookups, sessionStore)
        store.open("T1234")
        lookups.answer("T1234", InviteLookup.Dead.UsedUp)
        store.awaitInvite { it == null }
        sessionStore.addSession(aSessionData(isTokenValid = true))
        withContext(Dispatchers.Default) { withTimeout(5_000) { store.dead.first { it == null } } }
    }

    @Test
    fun `an invitation that couldn't be checked is kept`() = runTest {
        val lookups = Lookups()
        val store = createStore(lookups)
        store.open("T1234")
        lookups.answer("T1234", InviteLookup.Failed)
        store.awaitAnswerWritten()
        assertThat(store.pending.first()).isEqualTo(PendingInvite("T1234"))
    }

    @Test
    fun `a session that starts forgets the invitation`() = runTest {
        val sessionStore = InMemorySessionStore()
        val store = createStore(Lookups(), sessionStore)
        store.open("T1234")
        sessionStore.addSession(aSessionData(isTokenValid = true))
        assertThat(store.awaitInvite { it == null }).isNull()
    }

    @Test
    fun `an invitation stored while signed out is checked again at the next launch`() = runTest {
        val factory = SharedFileFactory()
        val first = Lookups()
        createStore(first, factory = factory).open("T1234")
        val second = Lookups()
        createStore(second, factory = factory)
        second.awaitAsked(1)
        assertThat(second.asked).containsExactly("T1234")
    }

    @Test
    fun `with a session nothing is checked at launch, and what was stored is forgotten`() = runTest {
        val factory = SharedFileFactory()
        createStore(Lookups(), factory = factory).open("T1234")
        val lookups = Lookups()
        val store = createStore(lookups, InMemorySessionStore(listOf(aSessionData(isTokenValid = true))), factory = factory)
        assertThat(store.awaitInvite { it == null }).isNull()
        withContext(Dispatchers.Default) { delay(200) }
        assertThat(lookups.asked).isEmpty()
    }

    @Test
    fun `what is stored survives a new process and holds no more than the invitation`() {
        val invite = PendingInvite("T1234", "Alice", "@alice:spiral.md")
        assertThat(decode(encode(invite))).isEqualTo(invite)
        assertThat(decode(encode(PendingInvite("T1234")))).isEqualTo(PendingInvite("T1234"))
        assertThat(decode("not json")).isNull()
        assertThat(decode("""{"inviterDisplayName":"Alice"}""")).isNull()
    }

    @Test
    fun `no toString holds the token`() {
        assertThat(PendingInvite("T1234", "Alice", "@alice:spiral.md").toString()).doesNotContain("T1234")
    }

    private class SharedFileFactory : io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory {
        private val file = java.io.File.createTempFile("invite", ".preferences_pb").apply { delete() }
        private val dataStore by lazy { androidx.datastore.preferences.core.PreferenceDataStoreFactory.create { file } }
        override fun create(name: String) = dataStore
    }

    private fun createStore(
        lookups: InviteLookupService,
        sessionStore: InMemorySessionStore = InMemorySessionStore(),
        factory: io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory = FakePreferenceDataStoreFactory(),
        request: Request = Request(),
    ) = DefaultPendingInviteStore(factory, lookups, sessionStore, request, scope)

    private class Request(
        override val isWaiting: Boolean = false,
        override var isInProgress: Boolean = isWaiting,
    ) : OAuthRequest {
        override fun onStrayCallback() = Unit
    }

    private suspend fun DefaultPendingInviteStore.awaitInvite(predicate: (PendingInvite?) -> Boolean): PendingInvite? =
        withContext(Dispatchers.Default) { withTimeout(WAIT_MS) { pending.filter(predicate).first() } }

    private suspend fun DefaultPendingInviteStore.awaitAnswerWritten() = withContext(Dispatchers.Default) { withTimeout(WAIT_MS) { awaitLookup() } }

    private suspend fun DefaultPendingInviteStore.awaitOfferAnswered() = withContext(Dispatchers.Default) { withTimeout(WAIT_MS) { awaitOfferLookup() } }

    private suspend fun Lookups.awaitAnswered(token: String) = withContext(Dispatchers.Default) {
        withTimeout(WAIT_MS) { while (token !in answered) delay(10) }
    }

    private suspend fun Lookups.awaitAsked(count: Int) = withContext(Dispatchers.Default) {
        withTimeout(WAIT_MS) { while (asked.size < count) delay(10) }
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
