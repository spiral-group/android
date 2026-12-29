/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.lookup

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason.BookChanged
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason.Opened
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason.Refreshed
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.LastRound
import io.element.android.libraries.spiralcontacts.api.MatchRefresh
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.api.RoundSaid
import io.element.android.libraries.spiralcontacts.api.lastRound
import io.element.android.libraries.spiralcontacts.api.said
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.libraries.spiralcontacts.test.FakeContactMatcher
import io.element.android.libraries.spiralcontacts.test.FakeOwnPhoneNumber
import io.element.android.libraries.spiralcontacts.test.FakePhoneBook
import io.element.android.libraries.spiralcontacts.test.FakePhoneBookChanges
import io.element.android.libraries.spiralcontacts.test.aKnownNumber
import io.element.android.libraries.spiralcontacts.test.noNumber
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsLookupTest {
    private val matcher = FakeContactMatcher()
    private val phoneBook = FakePhoneBook()
    private val changes = FakePhoneBookChanges()
    private val clock = FakeSystemClock(epochMillisResult = Instant.parse("2026-12-23T20:00:00Z").toEpochMilliseconds())

    /** When the server's day starts again, as Rust gives it. */
    private val midnight = Instant.parse("2026-12-24T00:00:00Z")
    private val failed = PhoneLookupResult.Failed(PhoneLookupFailure.Server(500))

    private fun TestScope.lookup(
        own: FakeOwnPhoneNumber = FakeOwnPhoneNumber(aKnownNumber()),
        store: FakeContactMatchStore = FakeContactMatchStore(),
        words: ContactsWords = FakeContactsWords(),
        sessionId: SessionId = A_SESSION_ID,
    ) = ContactsLookup(FakeMatrixClient(sessionId = sessionId), matcher, own, phoneBook, changes, store, words, clock, backgroundScope)

    private fun aMatch() = ContactMatch("id", "key", E164("+380501234567"), A_USER_ID_2)

    private fun aStoreWithAMatch() = FakeContactMatchStore(mapOf(A_SESSION_ID to listOf(aMatch())))

    /** The matches are gone, and what Rust kept of the phone book isn't. */
    private suspend fun aStoreWithAMemory() = FakeContactMatchStore().apply { remember(A_SESSION_ID, 0, "a memory") }

    private fun ended(result: PhoneLookupResult) = MatchRefresh.Ended(result)

    @Test
    fun `every opening and every pull makes a round, however soon, and the visit itself asks for nothing`() = runTest {
        val own = FakeOwnPhoneNumber(aKnownNumber())
        val lookup = lookup(own)
        repeat(2) {
            lookup.onShown()
            runCurrent()
        }
        repeat(2) {
            lookup.refresh()
            runCurrent()
        }
        assertThat(matcher.rounds).containsExactly(Opened, Opened, Refreshed, Refreshed).inOrder()
        assertThat(own.refreshes).isEqualTo(0)
        assertThat(lookup.progress.value.looks).isEqualTo(4)
    }

    /** One look whose round comes to [result], stored as the matcher does. */
    private suspend fun TestScope.saidAfter(lookup: ContactsLookup, store: FakeContactMatchStore, result: PhoneLookupResult): RoundSaid? {
        matcher.refreshResult = {
            val before = store.held(A_SESSION_ID).lastRound
            val lastRound = result.lastRound?.takeUnless { before?.outlasts(it, clock.epochMillis()) == true }
            store.remember(A_SESSION_ID, 0, "a memory", lastRound)
            ended(result)
        }
        lookup.onShown()
        runCurrent()
        return lookup.progress.value.said
    }

    @Test
    fun `a round that asked nothing takes back nothing of what the last one said`() = runTest {
        val store = FakeContactMatchStore()
        val lookup = lookup(store = store)
        // Nothing was said before it
        assertThat(saidAfter(lookup, store, PhoneLookupResult.NothingToAsk)).isEqualTo(RoundSaid.Nothing)
        for (result in listOf(failed, PhoneLookupResult.Matched(notAsked = 12, resetsAt = midnight), PhoneLookupResult.Matched(0, null))) {
            assertThat(saidAfter(lookup, store, result)).isEqualTo(result.said)
            assertThat(saidAfter(lookup, store, PhoneLookupResult.NothingToAsk)).isEqualTo(result.said)
        }
    }

    @Test
    fun `a failure is told until the next round, and when that has nothing to ask, the good word before it stands again`() = runTest {
        for (good in listOf(PhoneLookupResult.Matched(0, null), PhoneLookupResult.Matched(notAsked = 12, resetsAt = midnight))) {
            val store = FakeContactMatchStore()
            val lookup = lookup(store = store)
            saidAfter(lookup, store, good)
            assertThat(saidAfter(lookup, store, failed)).isEqualTo(RoundSaid.Failed)
            assertThat(saidAfter(lookup, store, PhoneLookupResult.NothingToAsk)).isEqualTo(good.said)
            // The same when the app was started again right after the failure
            saidAfter(lookup, store, failed)
            assertThat(saidAtTheStart(store)).containsExactly(good.said, good.said)
        }
    }

    /** What the app says at its next start, before and after a round that asked nothing. */
    private suspend fun TestScope.saidAtTheStart(store: FakeContactMatchStore, sessionId: SessionId = A_SESSION_ID): List<RoundSaid?> {
        matcher.refreshResult = { ended(PhoneLookupResult.NothingToAsk) }
        val lookup = lookup(store = store, sessionId = sessionId)
        val following = backgroundScope.launch { lookup.followBook() }
        runCurrent()
        val before = lookup.progress.value.said
        lookup.onShown()
        runCurrent()
        following.cancelAndJoin()
        return listOf(before, lookup.progress.value.said)
    }

    private suspend fun aStoreWhichSaid(said: RoundSaid) =
        FakeContactMatchStore().apply { remember(A_SESSION_ID, 0, "a memory", LastRound(said, midnight.takeIf { said == RoundSaid.LeftOver })) }

    @Test
    fun `what the last round said stays after a restart, whatever it was`() = runTest {
        for (said in listOf(RoundSaid.CheckedAll, RoundSaid.LeftOver, RoundSaid.Failed)) {
            assertThat(saidAtTheStart(aStoreWhichSaid(said))).containsExactly(said, said)
        }
        assertThat(saidAtTheStart(aStoreWithAMemory())).containsExactly(null, RoundSaid.Nothing).inOrder()
        // And a round that says something takes its place
        val lookup = lookup(store = aStoreWhichSaid(RoundSaid.Failed))
        matcher.refreshResult = { ended(PhoneLookupResult.Matched(0, null)) }
        lookup.onShown()
        runCurrent()
        assertThat(lookup.progress.value.said).isEqualTo(RoundSaid.CheckedAll)
    }

    @Test
    fun `«the rest tomorrow» stands until the day Rust names starts, after a restart and in an app that went on running`() = runTest {
        val kept = listOf(RoundSaid.LeftOver, RoundSaid.CheckedAll, RoundSaid.Failed).associateWith { aStoreWhichSaid(it) }
        val ofRunning = FakeContactMatchStore()
        val running = lookup(store = ofRunning)
        saidAfter(running, ofRunning, PhoneLookupResult.Matched(notAsked = 12, resetsAt = midnight))
        clock.epochMillisResult += 4.hours.inWholeMilliseconds - 1
        assertThat(saidAtTheStart(kept.getValue(RoundSaid.LeftOver))).containsExactly(RoundSaid.LeftOver, RoundSaid.LeftOver)
        running.onShown()
        runCurrent()
        assertThat(running.progress.value.said).isEqualTo(RoundSaid.LeftOver)
        // Midnight
        clock.epochMillisResult += 1
        assertThat(saidAtTheStart(kept.getValue(RoundSaid.LeftOver))).containsExactly(null, RoundSaid.Nothing).inOrder()
        running.onShown()
        runCurrent()
        assertThat(running.progress.value.said).isEqualTo(RoundSaid.Nothing)
        // The others are no promise of a day
        for (said in listOf(RoundSaid.CheckedAll, RoundSaid.Failed)) {
            assertThat(saidAtTheStart(kept.getValue(said))).containsExactly(said, said)
        }
    }

    @Test
    fun `what a round said is gone with a sign-out, and is not another account's`() = runTest {
        val store = aStoreWhichSaid(RoundSaid.CheckedAll)
        assertThat(saidAtTheStart(store, SessionId("@second:localhost"))).containsExactly(null, RoundSaid.Nothing).inOrder()
        store.clear(A_SESSION_ID)
        assertThat(saidAtTheStart(store)).containsExactly(null, RoundSaid.Nothing).inOrder()
    }

    @Test
    fun `an account that hasn't been told what is sent looks nobody up, and its phone book isn't read, though the phone's permission is there`() = runTest {
        val words = FakeContactsWords(accepted = false)
        val lookup = lookup(words = words)
        backgroundScope.launch { lookup.followBook() }
        lookup.onShown()
        runCurrent()
        lookup.refresh()
        runCurrent()
        assertThat(matcher.rounds).isEmpty()
        assertThat(changes.observers).isEqualTo(0)
        words.accept()
        lookup.refresh()
        runCurrent()
        assertThat(matcher.rounds).containsExactly(Refreshed)
        assertThat(changes.observers).isEqualTo(1)
    }

    @Test
    fun `a round goes on when nobody looks any more, and what is asked meanwhile waits for it, each once`() = runTest {
        val end = CompletableDeferred<Unit>()
        matcher.refreshResult = {
            end.await()
            ended(PhoneLookupResult.Matched(0, null))
        }
        val lookup = lookup()
        lookup.onShown()
        runCurrent()
        assertThat(lookup.progress.value.isRunning).isTrue()
        backgroundScope.launch { lookup.followBook() }
        runCurrent()
        repeat(2) { lookup.refresh() }
        lookup.onShown()
        runCurrent()
        assertThat(matcher.rounds).containsExactly(Opened)
        end.complete(Unit)
        runCurrent()
        assertThat(lookup.progress.value.isRunning).isFalse()
        // The pull is what the person waits for: it asks for all that the opening does, and the phone book's change isn't lost to it
        assertThat(matcher.rounds).containsExactly(Opened, Refreshed, BookChanged).inOrder()
    }

    @Test
    fun `without a number it is read at each visit, and nothing is looked up`() = runTest {
        for (state in listOf(noNumber(), OwnPhoneNumberState.Unavailable, OwnPhoneNumberState.Unknown)) {
            val own = FakeOwnPhoneNumber(state)
            val lookup = lookup(own)
            lookup.onShown()
            runCurrent()
            lookup.refresh()
            runCurrent()
            assertThat(own.refreshes).isEqualTo(2)
            assertThat(lookup.progress.value).isEqualTo(LookupProgress(looks = 2))
        }
        assertThat(matcher.rounds).isEmpty()
    }

    @Test
    fun `a visit whose read throws ends, and the next one looks again`() = runTest {
        val own = FakeOwnPhoneNumber(noNumber(), refreshResult = { error("the FFI") })
        val lookup = lookup(own)
        lookup.onShown()
        runCurrent()
        // A failure, and not a round that is still on its way
        assertThat(lookup.progress.value).isEqualTo(LookupProgress(looks = 1, said = RoundSaid.Failed))
        own.refreshResult = {
            state.value = aKnownNumber()
            true
        }
        lookup.onShown()
        runCurrent()
        assertThat(matcher.rounds).containsExactly(Opened)
    }

    @Test
    fun `a round that finds the account may not look up reads its number again`() = runTest {
        for (refusal in listOf(PhoneLookupResult.NumberRequired, PhoneLookupResult.Unavailable, PhoneLookupResult.NotForThisAccount)) {
            matcher.refreshResult = { ended(refusal) }
            val own = FakeOwnPhoneNumber(aKnownNumber())
            lookup(own).onShown()
            runCurrent()
            assertThat(own.refreshes).isEqualTo(1)
        }
    }

    @Test
    fun `a phone book that changed has whoever left it taken out, a burst of changes once, and the list says nothing of it`() = runTest {
        val lookup = lookup()
        lookup.onShown()
        runCurrent()
        val shown = lookup.progress.value
        val following = launch { lookup.followBook() }
        runCurrent()
        // What changed while the app didn't run
        assertThat(matcher.rounds).containsExactly(Opened, BookChanged).inOrder()
        repeat(3) {
            changes.change()
            advanceTimeBy(BOOK_PAUSE - 1.milliseconds)
        }
        assertThat(matcher.rounds).hasSize(2)
        advanceTimeBy(2.milliseconds)
        assertThat(matcher.rounds).containsExactly(Opened, BookChanged, BookChanged).inOrder()
        assertThat(lookup.progress.value).isEqualTo(shown)
        // The session's screens are gone: nothing is observed any more
        following.cancel()
        runCurrent()
        assertThat(changes.observers).isEqualTo(0)
    }

    @Test
    fun `a change of the phone book shows no sign of a round while it runs, nor when it fails`() = runTest {
        matcher.refreshResult = { error("the FFI") }
        val lookup = lookup()
        val seen = mutableListOf<LookupProgress>()
        backgroundScope.launch { lookup.progress.collect(seen::add) }
        backgroundScope.launch { lookup.followBook() }
        runCurrent()
        assertThat(matcher.rounds).containsExactly(BookChanged)
        assertThat(seen).containsExactly(LookupProgress())
        // And the next one is made all the same
        changes.change()
        advanceTimeBy(BOOK_PAUSE + 1.milliseconds)
        assertThat(matcher.rounds).containsExactly(BookChanged, BookChanged)
    }

    @Test
    fun `without the permission the phone book isn't observed, and all that is left of it goes by Rust's rule, also with no match left`() = runTest {
        phoneBook.canRead = false
        lookup().run {
            backgroundScope.launch { followBook() }
            onShown()
        }
        runCurrent()
        assertThat(matcher.rounds).isEmpty()
        assertThat(changes.observers).isEqualTo(0)
        for (store in listOf(aStoreWithAMatch(), aStoreWithAMemory())) {
            matcher.rounds.clear()
            backgroundScope.launch { lookup(store = store).followBook() }
            runCurrent()
            assertThat(matcher.rounds).containsExactly(BookChanged)
            lookup(own = FakeOwnPhoneNumber(OwnPhoneNumberState.Unknown), store = store).onShown()
            runCurrent()
            assertThat(matcher.rounds).containsExactly(BookChanged, BookChanged)
        }
    }

    @Test
    fun `at the session's start the number is read whatever was known, and the phone book is checked without waiting for it`() = runTest {
        val own = FakeOwnPhoneNumber(aKnownNumber(), refreshResult = { awaitCancellation() })
        backgroundScope.launch { ContactsAtSessionStart(lookup(own), own).run() }
        runCurrent()
        assertThat(own.refreshes).isEqualTo(1)
        assertThat(matcher.rounds).containsExactly(BookChanged)
        assertThat(changes.observers).isEqualTo(1)
        // One that throws doesn't end the watch
        val broken = FakeOwnPhoneNumber(aKnownNumber(), refreshResult = { error("the FFI") })
        backgroundScope.launch { ContactsAtSessionStart(lookup(broken), broken).run() }
        runCurrent()
        assertThat(changes.observers).isEqualTo(2)
    }
}
