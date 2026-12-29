/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.contacts.ContactStoreChange
import io.element.android.libraries.matrix.api.spiral.contacts.NewContactMatch
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneBookEntry
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupOutcome
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStart
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStep
import io.element.android.libraries.matrix.api.spiral.contacts.StoredContactMatch
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.contacts.FakePhoneLookupRound.Given
import io.element.android.libraries.matrix.test.spiral.contacts.FakeSpiralPhoneLookupRules
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.LastRound
import io.element.android.libraries.spiralcontacts.api.MatchRefresh
import io.element.android.libraries.spiralcontacts.api.PhoneBookNumber
import io.element.android.libraries.spiralcontacts.api.PhoneNumberNormalizer
import io.element.android.libraries.spiralcontacts.api.RoundSaid
import io.element.android.libraries.spiralcontacts.api.StoredContacts
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.libraries.spiralcontacts.test.FakePhoneBook
import io.element.android.libraries.spiralcontacts.test.FakePhoneLookupClient
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import timber.log.Timber
import java.util.concurrent.Executors
import kotlin.time.Instant

/**
 * The matcher does what the round says, no more: what the round decides is Rust's, run on a device (`ContactMatcherOnDeviceTest`, and the
 * SDK's vectors in `SpiralPhoneLookupVectorsTest`).
 */
class DefaultContactMatcherTest {
    private val sessionId = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val taras = UserId("@taras:spiral.md")
    private val zoya = UserId("@zoya:spiral.md")
    private val olenaNumber = E164("+380501234567")
    private val tarasNumber = E164("+380671234567")
    private val matched = PhoneLookupResult.Matched(notAsked = 0, resetsAt = null)
    private val failed = PhoneLookupResult.Failed(PhoneLookupFailure.Server(500))

    private val client = FakePhoneLookupClient()
    private val book = FakePhoneBook()
    private val regions = mutableListOf<String?>()
    private val stays = mutableMapOf<UserId, Boolean>()
    private val profilesRead = mutableListOf<UserId>()
    private var onProfileRead: suspend () -> Unit = {}
    private var dispatchers = CoroutineDispatchers(io = Dispatchers.Unconfined, computation = Dispatchers.Unconfined, main = Dispatchers.Unconfined)

    /** Numbers written as digits get Ukraine's code; anything else without a `+` is not a number. */
    private val normalizer = PhoneNumberNormalizer { raw, region ->
        regions += region
        when {
            raw.startsWith("+") -> E164(raw)
            raw.startsWith("0") -> E164("+38$raw")
            else -> null
        }
    }

    private fun TestScope.matcher(
        rules: FakeSpiralPhoneLookupRules,
        store: FakeContactMatchStore,
        sessionScope: CoroutineScope = backgroundScope,
    ) = DefaultContactMatcher(
        matrixClient = FakeMatrixClient(
            sessionId = sessionId,
            spiral = FakeSpiralClient(contactMatchStaysResult = {
                profilesRead += it
                onProfileRead()
                stays[it] ?: true
            }),
        ),
        rules = rules,
        client = client,
        phoneBook = book,
        normalizer = normalizer,
        store = store,
        clock = FakeSystemClock(epochMillisResult = NOW),
        dispatchers = dispatchers,
        sessionCoroutineScope = sessionScope,
    )

    private fun bookOf(vararg entries: Pair<String, String>) {
        book.numbersResult = { Result.success(entries.map { (key, number) -> PhoneBookNumber(key, number) }) }
    }

    private fun seeded(vararg matches: ContactMatch) = FakeContactMatchStore(mapOf(sessionId to matches.toList()))

    private fun done(store: ContactStoreChange, result: PhoneLookupResult = matched, checkProfiles: List<String> = emptyList()) =
        PhoneLookupStep.Done(PhoneLookupOutcome(result, store, checkProfiles))

    private fun aRound(end: PhoneLookupStep, vararg lookups: PhoneLookupStep.Lookup) =
        listOf(PhoneLookupStep.ReadStatus, PhoneLookupStep.ReadBook("UA"), *lookups, end)

    @Test
    fun `each step is done and answered as it came, and the round is closed`() = runTest {
        bookOf("a" to "0501234567")
        client.statusResult = { PhoneLookupAnswer.Http(200, "the status") }
        client.lookupResult = { hashes -> if (hashes == listOf("h1", "h2")) PhoneLookupAnswer.Http(200, "the first") else PhoneLookupAnswer.NoAnswer(true) }
        val script = aRound(done(ContactStoreChange.Leave), PhoneLookupStep.Lookup(1, listOf("h1", "h2")), PhoneLookupStep.Lookup(2, listOf("h3")))
        val rules = FakeSpiralPhoneLookupRules(script)
        assertThat(matcher(rules, seeded()).refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.Ended(matched))
        val round = rules.rounds.single()
        assertThat(round.start).isEqualTo(PhoneLookupStart(canReadContacts = true, PhoneLookupReason.Refreshed, NOW, memory = null, lastStatus = null))
        assertThat(round.given).containsExactly(
            Given.Start,
            Given.Status(PhoneLookupAnswer.Http(200, "the status")),
            Given.Book(listOf(PhoneBookEntry(0, "+380501234567")), emptyList(), cursor = null),
            Given.Answer(1, PhoneLookupAnswer.Http(200, "the first")),
            Given.Answer(2, PhoneLookupAnswer.NoAnswer(mayHaveBeenSent = true)),
        ).inOrder()
        assertThat(client.lookups).containsExactly(listOf("h1", "h2"), listOf("h3")).inOrder()
        // The region the round names
        assertThat(regions).containsExactly("UA")
        assertThat(round.isClosed).isTrue()
    }

    @Test
    fun `without the permission Rust is told so, and nothing is read or sent`() = runTest {
        book.canRead = false
        val rules = FakeSpiralPhoneLookupRules(listOf(done(ContactStoreChange.Empty, PhoneLookupResult.NoContactsPermission)))
        val store = seeded(ContactMatch("id", "a", olenaNumber, olena))
        assertThat(matcher(rules, store).refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NoContactsPermission))
        assertThat(rules.rounds.single().start.canReadContacts).isFalse()
        assertThat(client.statusCalls).isEqualTo(0)
        assertThat(book.reads).isEqualTo(0)
        assertThat(store.cleared).containsExactly(sessionId)
    }

    // The FFI's «contact»: a LOOKUP_KEY holds the contact's name
    @Test
    fun `contacts go to Rust as numbers of this round, and no LOOKUP_KEY does`() = runTest {
        val nameKey = "0r1-Olena"
        val store = FakeContactMatchStore()
        store.write(sessionId, 0, "the cursor", "a memory") {
            listOf(ContactMatch("s1", nameKey, olenaNumber, olena), ContactMatch("s2", "0r9-Gone", tarasNumber, taras))
        }
        // «12» is no number: not an entry, though its contact is counted. Olena's second number is her contact's
        bookOf("0r2-Dentist" to "12", nameKey to "0501234567", "0r3-Taras" to "0671234567", nameKey to "+380441234567")
        val rules = FakeSpiralPhoneLookupRules(aRound(done(ContactStoreChange.Leave)))
        matcher(rules, store).refresh(PhoneLookupReason.Refreshed)
        val given = rules.rounds.single().given.filterIsInstance<Given.Book>().single()
        assertThat(given.entries)
            .containsExactly(PhoneBookEntry(1, "+380501234567"), PhoneBookEntry(2, "+380671234567"), PhoneBookEntry(1, "+380441234567"))
            .inOrder()
        assertThat(given.stored).containsExactly(
            StoredContactMatch("s1", contact = 1, number = "+380501234567", userId = olena.value),
            StoredContactMatch("s2", contact = null, number = "+380671234567", userId = taras.value),
        ).inOrder()
        assertThat(given.cursor).isEqualTo("the cursor")
    }

    @Test
    fun `a write keeps what it names, adds under the entry's own contact and number, and keeps the cursor and the memory`() = runTest {
        val kept = ContactMatch("kept", "a", olenaNumber, olena)
        val store = seeded(kept, ContactMatch("dropped", "c", tarasNumber, taras))
        bookOf("a" to "0501234567", "b" to "0501234567", "c" to "0671234567")
        // «gone» was removed from the store while the round ran: it stays removed
        val add = listOf(NewContactMatch(1, olena.value), NewContactMatch(2, zoya.value))
        val write = ContactStoreChange.Write("next", "a memory", keep = listOf("kept", "gone"), add = add)
        assertThat(matcher(FakeSpiralPhoneLookupRules(aRound(done(write))), store).refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.Ended(matched))
        val stored = store.current(sessionId)
        assertThat(stored.map { Triple(it.lookupKey, it.number, it.userId) })
            .containsExactly(Triple("a", olenaNumber, olena), Triple("b", olenaNumber, olena), Triple("c", tarasNumber, zoya))
            .inOrder()
        assertThat(stored.first()).isEqualTo(kept)
        assertThat(stored.map { it.localId }.toSet()).hasSize(3)
        assertThat(store.held(sessionId)).isEqualTo(StoredContacts(stored, "next", "a memory", LastRound(RoundSaid.CheckedAll)))
    }

    @Test
    fun `the store is left, or emptied with its cursor and memory, as the round says`() = runTest {
        val match = ContactMatch("id", "a", olenaNumber, olena)
        val store = FakeContactMatchStore()
        store.write(sessionId, 0, "c", "a memory") { listOf(match) }
        val rules = FakeSpiralPhoneLookupRules(
            listOf(PhoneLookupStep.ReadStatus, done(ContactStoreChange.Leave, PhoneLookupResult.Unavailable)),
            listOf(PhoneLookupStep.ReadStatus, done(ContactStoreChange.Empty, PhoneLookupResult.NumberRequired)),
        )
        val matcher = matcher(rules, store)
        assertThat(matcher.refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.Unavailable))
        assertThat(store.held(sessionId)).isEqualTo(StoredContacts(listOf(match), "c", "a memory"))
        assertThat(matcher.refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NumberRequired))
        assertThat(store.held(sessionId).isEmpty).isTrue()
    }

    @Test
    fun `an unreadable book is said to be one, never an empty one`() = runTest {
        book.numbersResult = { Result.failure(SecurityException("revoked")) }
        val rules = FakeSpiralPhoneLookupRules(aRound(done(ContactStoreChange.Leave, PhoneLookupResult.BookUnreadable)))
        assertThat(matcher(rules, seeded()).refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.BookUnreadable))
        assertThat(rules.rounds.single().given.last()).isEqualTo(Given.BookUnreadable)
    }

    @Test
    fun `an unreadable store gives Rust neither matches nor a cursor, and a failed write is no success`() = runTest {
        bookOf("a" to "0501234567")
        val store = FakeContactMatchStore(failReads = true, failWrites = true)
        val rules = FakeSpiralPhoneLookupRules(aRound(done(ContactStoreChange.Write(null, "a memory", emptyList(), emptyList()))))
        assertThat(matcher(rules, store).refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.NotStored)
        val given = rules.rounds.single().given.filterIsInstance<Given.Book>().single()
        assertThat(given.stored).isEmpty()
        assertThat(given.cursor).isNull()
    }

    @Test
    fun `a sign-out during a round sends nothing more and writes nothing back`() = runTest {
        bookOf("a" to "0501234567")
        val store = FakeContactMatchStore()
        client.lookupResult = {
            store.clear(sessionId)
            PhoneLookupAnswer.Http(200, "found")
        }
        val write = done(ContactStoreChange.Write("c", "a memory", emptyList(), listOf(NewContactMatch(0, olena.value))), checkProfiles = listOf(olena.value))
        val rules = FakeSpiralPhoneLookupRules(
            aRound(write, PhoneLookupStep.Lookup(1, listOf("h1"))),
            aRound(write, PhoneLookupStep.Lookup(1, listOf("h1")), PhoneLookupStep.Lookup(2, listOf("h2"))),
        )
        val matcher = matcher(rules, store)
        assertThat(matcher.refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.NotStored)
        assertThat(store.held(sessionId).isEmpty).isTrue()
        // With a batch left: the second isn't sent
        assertThat(matcher.refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.NotStored)
        assertThat(client.lookups).containsExactly(listOf("h1"), listOf("h1"))
        assertThat(rules.rounds.map { it.isClosed }).containsExactly(true, true)
        runCurrent()
        assertThat(profilesRead).isEmpty()
    }

    @Test
    fun `a round whose end empties the store leaves alone what a new sign-in wrote meanwhile`() = runTest {
        val store = FakeContactMatchStore()
        val newer = ContactMatch("new", "a", olenaNumber, olena)
        client.statusResult = {
            store.clear(sessionId)
            store.update(sessionId, store.generation(sessionId)) { listOf(newer) }
            PhoneLookupAnswer.Http(403, "refused")
        }
        val rules = FakeSpiralPhoneLookupRules(listOf(PhoneLookupStep.ReadStatus, done(ContactStoreChange.Empty, PhoneLookupResult.NumberRequired)))
        assertThat(matcher(rules, store).refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.NotStored)
        assertThat(store.current(sessionId)).containsExactly(newer)
    }

    @Test
    fun `a refresh given up on frees its round and changes nothing`() = runTest {
        val match = ContactMatch("id", "a", olenaNumber, olena)
        val store = seeded(match)
        client.statusResult = { awaitCancellation() }
        val rules = FakeSpiralPhoneLookupRules(listOf(PhoneLookupStep.ReadStatus))
        val matcher = matcher(rules, store)
        val refresh = launch { matcher.refresh(PhoneLookupReason.Refreshed) }
        runCurrent()
        assertThat(rules.rounds.single().isClosed).isFalse()
        refresh.cancel()
        runCurrent()
        assertThat(rules.rounds.single().isClosed).isTrue()
        assertThat(store.current(sessionId)).containsExactly(match)
    }

    @Test
    fun `two refreshes are two rounds, one after the other`() = runTest {
        val answer = CompletableDeferred<PhoneLookupAnswer>()
        client.statusResult = { answer.await() }
        val script = listOf(PhoneLookupStep.ReadStatus, done(ContactStoreChange.Leave))
        val rules = FakeSpiralPhoneLookupRules(script, script)
        val matcher = matcher(rules, seeded())
        val both = List(2) { async { matcher.refresh(PhoneLookupReason.Refreshed) } }
        runCurrent()
        assertThat(rules.rounds).hasSize(1)
        answer.complete(PhoneLookupAnswer.NotSent)
        both.forEach { assertThat(it.await()).isEqualTo(MatchRefresh.Ended(matched)) }
        assertThat(rules.rounds).hasSize(2)
    }

    @Test
    fun `a refresh that waited behind another asks nothing once the session has ended`() = runTest {
        val answer = CompletableDeferred<PhoneLookupAnswer>()
        client.statusResult = { answer.await() }
        val script = listOf(PhoneLookupStep.ReadStatus, done(ContactStoreChange.Leave))
        val rules = FakeSpiralPhoneLookupRules(script, script)
        val sessionScope = CoroutineScope(Job())
        val matcher = matcher(rules, seeded(), sessionScope)
        // From a page of its own scope, which the sign-out doesn't cancel
        val both = List(2) { async { matcher.refresh(PhoneLookupReason.Refreshed) } }
        runCurrent()
        sessionScope.cancel()
        answer.complete(PhoneLookupAnswer.NotSent)
        both[0].await()
        assertThat(both[1].await()).isEqualTo(MatchRefresh.NotStored)
        assertThat(rules.rounds).hasSize(1)
    }

    @Test
    fun `the round runs off the caller's thread`() = runTest {
        val computation = Executors.newSingleThreadExecutor { Thread(it, "spiral-computation") }.asCoroutineDispatcher()
        dispatchers = CoroutineDispatchers(io = Dispatchers.Unconfined, computation = computation, main = Dispatchers.Unconfined)
        bookOf("a" to "0501234567")
        val rules = FakeSpiralPhoneLookupRules(aRound(done(ContactStoreChange.Leave), PhoneLookupStep.Lookup(1, listOf("h"))))
        computation.use { matcher(rules, seeded()).refresh(PhoneLookupReason.Refreshed) }
        assertThat(rules.rounds.single().threads.map { it.substringBefore(" @") }.toSet()).containsExactly("spiral-computation")
    }

    // The operator, 2026-12-21: whoever's profile is gone goes from the matches
    @Test
    fun `after a round the people it names are checked, and whoever doesn't stay goes, the cursor stays`() = runTest {
        val matches = listOf(ContactMatch("1", "a", olenaNumber, olena), ContactMatch("2", "b", tarasNumber, taras), ContactMatch("3", "c", tarasNumber, taras))
        val store = seeded(*matches.toTypedArray())
        bookOf("a" to "0501234567")
        stays[taras] = false
        val write = ContactStoreChange.Write("c", "a memory", keep = listOf("1", "2", "3"), add = emptyList())
        val rules = FakeSpiralPhoneLookupRules(aRound(done(write, checkProfiles = listOf(olena.value, taras.value))))
        assertThat(matcher(rules, store).refresh(PhoneLookupReason.Refreshed)).isEqualTo(MatchRefresh.Ended(matched))
        runCurrent()
        assertThat(profilesRead).containsExactly(olena, taras).inOrder()
        assertThat(store.current(sessionId)).containsExactly(matches[0])
        assertThat(store.held(sessionId).cursor).isEqualTo("c")
    }

    @Test
    fun `a sign-out during the check of profiles takes nothing from the next session, and reads no more`() = runTest {
        val newer = ContactMatch("new", "a", tarasNumber, taras)
        val store = seeded(ContactMatch("1", "a", tarasNumber, taras), ContactMatch("2", "b", olenaNumber, olena))
        stays[taras] = false
        onProfileRead = {
            store.clear(sessionId)
            store.update(sessionId, store.generation(sessionId)) { listOf(newer) }
        }
        val rules = FakeSpiralPhoneLookupRules(aRound(done(ContactStoreChange.Leave, checkProfiles = listOf(taras.value, olena.value))))
        matcher(rules, store).refresh(PhoneLookupReason.Refreshed)
        runCurrent()
        assertThat(profilesRead).containsExactly(taras)
        assertThat(store.current(sessionId)).containsExactly(newer)
    }

    @Test
    fun `a round starts with its reason, what the last one kept, and the newest answer about the number`() = runTest {
        val store = FakeContactMatchStore()
        val rules = FakeSpiralPhoneLookupRules(
            *PhoneLookupReason.entries.map { listOf(done(ContactStoreChange.Leave, PhoneLookupResult.NothingToAsk)) }.toTypedArray(),
            listOf(done(ContactStoreChange.Leave)),
        )
        val matcher = matcher(rules, store)
        client.lastStatus = PhoneLookupAnswer.Http(200, "the number's page")
        store.remember(sessionId, 0, "a memory")
        PhoneLookupReason.entries.forEach { matcher.refresh(it) }
        assertThat(rules.rounds.map { it.start })
            .containsExactlyElementsIn(PhoneLookupReason.entries.map { PhoneLookupStart(true, it, NOW, "a memory", client.lastStatus) })
            .inOrder()
        assertThat(client.statusCalls).isEqualTo(0)
        // A store that can't be read has none
        store.failReads = true
        matcher.refresh(PhoneLookupReason.Opened)
        assertThat(rules.rounds.last().start.memory).isNull()
    }

    @Test
    fun `a round that failed early replaces the memory alone, and not after a sign-out`() = runTest {
        val match = ContactMatch("id", "a", olenaNumber, olena)
        val store = FakeContactMatchStore()
        store.write(sessionId, 0, "c", "before") { listOf(match) }
        val script = listOf(PhoneLookupStep.ReadStatus, done(ContactStoreChange.Remember("after"), failed))
        val matcher = matcher(FakeSpiralPhoneLookupRules(script, script), store)
        assertThat(matcher.refresh(PhoneLookupReason.Opened)).isEqualTo(MatchRefresh.Ended(failed))
        assertThat(store.held(sessionId)).isEqualTo(StoredContacts(listOf(match), "c", "after", LastRound(RoundSaid.Failed)))
        client.statusResult = {
            store.clear(sessionId)
            PhoneLookupAnswer.NotSent
        }
        assertThat(matcher.refresh(PhoneLookupReason.Opened)).isEqualTo(MatchRefresh.NotStored)
        assertThat(store.held(sessionId).isEmpty).isTrue()
    }

    @Test
    fun `what a round said is stored by whichever change the store gets, and a failure or nothing to say leaves a good word that stands`() = runTest {
        val store = FakeContactMatchStore()
        val write = ContactStoreChange.Write("c", "a memory", emptyList(), emptyList())
        val later = Instant.fromEpochMilliseconds(NOW + 1)
        val now = Instant.fromEpochMilliseconds(NOW)
        fun overTheDay(until: Instant?) = PhoneLookupResult.Failed(PhoneLookupFailure.QuotaReached(null, until))
        val checkedAll = LastRound(RoundSaid.CheckedAll)
        val restLater = LastRound(RoundSaid.LeftOver, later)
        val rounds = listOf(
            // Nothing was ever kept: a failure that left the store alone is there all the same
            done(ContactStoreChange.Leave, failed) to LastRound(RoundSaid.Failed),
            done(write, PhoneLookupResult.Matched(notAsked = 12, resetsAt = later)) to restLater,
            done(write, PhoneLookupResult.NothingToAsk) to restLater,
            done(ContactStoreChange.Leave, PhoneLookupResult.Unavailable) to restLater,
            done(ContactStoreChange.Remember("a pause"), failed) to restLater,
            done(write, matched) to checkedAll,
            done(ContactStoreChange.Leave, PhoneLookupResult.BookUnreadable) to checkedAll,
            done(write, failed) to checkedAll,
            done(write, overTheDay(now)) to LastRound(RoundSaid.LeftOver, now),
            // Whose day is over by now: no good word any more
            done(write, failed) to LastRound(RoundSaid.Failed),
            done(write, overTheDay(later)) to restLater,
            done(ContactStoreChange.Empty, PhoneLookupResult.NumberRequired) to null,
        )
        val matcher = matcher(FakeSpiralPhoneLookupRules(*rounds.map { listOf(it.first) }.toTypedArray()), store)
        rounds.forEachIndexed { at, (round, kept) ->
            matcher.refresh(PhoneLookupReason.Opened)
            assertWithMessage("$at: $round").that(store.held(sessionId).lastRound).isEqualTo(kept)
        }
        assertThat(store.held(sessionId).isEmpty).isTrue()
    }

    @Test
    fun `a phone book that changed and couldn't be read takes nothing of what was said`() = runTest {
        val store = FakeContactMatchStore()
        val said = LastRound(RoundSaid.CheckedAll)
        store.remember(sessionId, 0, "a memory", said)
        val unreadable = done(ContactStoreChange.Leave, PhoneLookupResult.BookUnreadable)
        matcher(FakeSpiralPhoneLookupRules(listOf(unreadable)), store).refresh(PhoneLookupReason.BookChanged)
        assertThat(store.held(sessionId).lastRound).isEqualTo(said)
    }

    // The invariant of the lane: a log or a crash report names nobody, whatever a round came to
    @Test
    fun `a round leaves no number, name, person, hash or mark in the log`() = runTest {
        val lines = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += "$message ${t?.stackTraceToString().orEmpty()}"
            }
        }
        val secrets = listOf("380501234567", "0501234567", "0r1-Olena", "olena", "the-hash", "the-mark")
        Timber.plant(tree)
        try {
            bookOf("0r1-Olena" to "0501234567")
            client.lookupResult = { PhoneLookupAnswer.Http(200, secrets.joinToString()) }
            val write = ContactStoreChange.Write("the-hash", "the-mark", keep = listOf("id"), add = listOf(NewContactMatch(0, olena.value)))
            val lookup = PhoneLookupStep.Lookup(1, listOf("the-hash"))
            val rules = FakeSpiralPhoneLookupRules(
                aRound(done(write, checkProfiles = listOf(olena.value)), lookup),
                aRound(done(ContactStoreChange.Remember("the-mark"), failed), lookup),
                aRound(done(ContactStoreChange.Leave, PhoneLookupResult.BookUnreadable)),
            )
            val matcher = matcher(rules, FakeContactMatchStore())
            repeat(2) { matcher.refresh(PhoneLookupReason.Refreshed) }
            book.numbersResult = { Result.failure(IllegalStateException(secrets.joinToString())) }
            matcher.refresh(PhoneLookupReason.BookChanged)
            runCurrent()
        } finally {
            Timber.uproot(tree)
        }
        assertThat(lines).hasSize(4)
        assertThat(lines.filter { line -> secrets.any { it in line } }).isEmpty()
    }

    private companion object {
        const val NOW = 1_797_800_000_000L
    }
}
