/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.contacts.ContactStoreChange
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneBookEntry
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupOutcome
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupRound
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStart
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStep
import io.element.android.libraries.matrix.api.spiral.contacts.SpiralPhoneLookupRules
import io.element.android.libraries.matrix.api.spiral.contacts.StoredContactMatch
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.ContactMatcher
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.LastRound
import io.element.android.libraries.spiralcontacts.api.MatchRefresh
import io.element.android.libraries.spiralcontacts.api.PhoneBook
import io.element.android.libraries.spiralcontacts.api.PhoneLookupClient
import io.element.android.libraries.spiralcontacts.api.PhoneNumberNormalizer
import io.element.android.libraries.spiralcontacts.api.StoredContacts
import io.element.android.libraries.spiralcontacts.api.lastRound
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.UUID

/**
 * Drives Rust's round (`SpiralPhoneLookupRules`): does each step it names, gives the answer back, and does with the store what it says.
 * What is asked, how many, in what order, what a refusal means and which matches stay is all decided there.
 *
 * One round at a time for the account, so that two taps never spend the day twice. Contacts go to Rust as numbers that mean nothing
 * outside the round: a `LOOKUP_KEY` holds a name, and never leaves [Book]. Logs carry counts only.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultContactMatcher(
    private val matrixClient: MatrixClient,
    private val rules: SpiralPhoneLookupRules,
    private val client: PhoneLookupClient,
    private val phoneBook: PhoneBook,
    private val normalizer: PhoneNumberNormalizer,
    private val store: ContactMatchStore,
    private val clock: SystemClock,
    private val dispatchers: CoroutineDispatchers,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) : ContactMatcher {
    private val sessionId = matrixClient.sessionId
    private val mutex = Mutex()
    private var profileCheck: Job? = null

    override suspend fun refresh(reason: PhoneLookupReason): MatchRefresh = mutex.withLock {
        // Signed out while it waited for its turn; a page's own scope may outlive the session's
        if (!sessionCoroutineScope.isActive) return MatchRefresh.NotStored
        // Read first: a sign-out from here on makes every write below a no-op
        val generation = store.generation(sessionId)
        // Thousands of numbers parsed and hashed, answers of a thousand people read: CPU work, off the caller's thread
        withContext(dispatchers.computation) {
            val kept = store.stored(sessionId).getOrNull()
            // Closed however it ends: the hashes go with it
            val start = PhoneLookupStart(
                canReadContacts = phoneBook.canRead(),
                reason = reason,
                nowMs = clock.epochMillis(),
                memory = kept?.memory,
                lastStatus = client.lastStatus,
            )
            rules.round(start).use { drive(it, start, kept?.lastRound, generation) }
        }
    }

    private suspend fun drive(round: PhoneLookupRound, start: PhoneLookupStart, before: LastRound?, generation: Long): MatchRefresh {
        var book = Book.NONE
        var step = round.start()
        while (true) {
            step = when (val now = step) {
                PhoneLookupStep.ReadStatus -> round.status(client.status())
                is PhoneLookupStep.ReadBook -> {
                    val read = readBook(now.region)
                    if (read == null) {
                        round.bookUnreadable()
                    } else {
                        book = read
                        // An unreadable store gives neither: the round fills it again
                        val stored = store.stored(sessionId).getOrDefault(StoredContacts.NONE)
                        round.book(book.entries, stored.matches.map(book::toRust), stored.cursor)
                    }
                }
                is PhoneLookupStep.Lookup -> {
                    // Signed out meanwhile: nothing more is sent
                    if (store.generation(sessionId) != generation) return MatchRefresh.NotStored
                    round.answer(now.batch, client.lookup(now.hashes))
                }
                is PhoneLookupStep.Done -> return finish(now.outcome, book, now.outcome.lastRound(start, before), generation)
                // Each step's own answer was given, so it can't be: nothing is changed then
                null -> return MatchRefresh.NotStored
            }
        }
    }

    private suspend fun readBook(region: String?): Book? {
        val numbers = phoneBook.numbers().getOrElse {
            Timber.w("The phone book could not be read: ${it.javaClass.simpleName}")
            return null
        }
        val contacts = LinkedHashMap<String, Int>()
        val lookupKeys = mutableListOf<String>()
        val entries = mutableListOf<PhoneBookEntry>()
        for (number in numbers) {
            val contact = contacts.getOrPut(number.lookupKey) { contacts.size }
            val e164 = normalizer.toE164(number.number, region) ?: continue
            entries += PhoneBookEntry(contact, e164.value)
            lookupKeys += number.lookupKey
        }
        return Book(entries, lookupKeys, contacts)
    }

    /** The word to keep in the place of the one [before]; null leaves that. Of a phone book that changed the list says nothing, whatever came of it. */
    private fun PhoneLookupOutcome.lastRound(start: PhoneLookupStart, before: LastRound?): LastRound? =
        result.lastRound.takeIf { start.reason != PhoneLookupReason.BookChanged }?.takeUnless { before?.outlasts(it, start.nowMs) == true }

    private suspend fun finish(outcome: PhoneLookupOutcome, book: Book, lastRound: LastRound?, generation: Long): MatchRefresh {
        val isDone = when (val change = outcome.store) {
            ContactStoreChange.Leave -> lastRound == null || store.remember(sessionId, generation, memory = null, lastRound)
            is ContactStoreChange.Remember -> store.remember(sessionId, generation, change.memory, lastRound)
            // Not after a sign-out: it was emptied then, and may already be another session's
            ContactStoreChange.Empty -> (store.generation(sessionId) == generation).also { if (it) store.clear(sessionId) }
            is ContactStoreChange.Write -> {
                val keep = change.keep.toSet()
                val added = change.add.map { book.match(it.entry, it.userId) }
                store.write(sessionId, generation, change.cursor, change.memory, lastRound) { before -> before.filter { it.localId in keep } + added }
            }
        }
        Timber.i("Contacts matched: ${book.entries.size} numbers, $outcome, stored: $isDone")
        if (!isDone) return MatchRefresh.NotStored
        checkProfiles(outcome.checkProfiles, generation)
        return MatchRefresh.Ended(outcome.result)
    }

    /**
     * Reads each profile, one after another, and takes whoever doesn't stay out of the store at once. In the session's scope, so that a
     * slow network doesn't hold the round's answer back: the list shows the matches meanwhile. A newer check takes the place of an older one,
     * and a sign-out since [generation] ends it.
     */
    private fun checkProfiles(userIds: List<String>, generation: Long) {
        if (userIds.isEmpty()) return
        profileCheck?.cancel()
        profileCheck = sessionCoroutineScope.launch(dispatchers.computation) {
            for (userId in userIds.map(::UserId)) {
                if (store.generation(sessionId) != generation) return@launch
                if (!matrixClient.spiral.contactMatchStays(userId)) {
                    store.update(sessionId, generation) { matches -> matches.filterNot { it.userId == userId } }
                }
            }
        }
    }

    /**
     * The phone book as this round counts it.
     *
     * @property entries what Rust gets: a contact is its place in the order the book was read.
     * @param lookupKeys each entry's `LOOKUP_KEY`, by the entry's place.
     * @param contacts each `LOOKUP_KEY`'s contact.
     */
    private class Book(val entries: List<PhoneBookEntry>, private val lookupKeys: List<String>, private val contacts: Map<String, Int>) {
        fun toRust(match: ContactMatch) = StoredContactMatch(
            id = match.localId,
            contact = contacts[match.lookupKey],
            number = match.number.value,
            userId = match.userId.value,
        )

        fun match(entry: Int, userId: String) = ContactMatch(
            localId = UUID.randomUUID().toString(),
            lookupKey = lookupKeys[entry],
            number = E164(entries[entry].number),
            userId = UserId(userId),
        )

        companion object {
            val NONE = Book(emptyList(), emptyList(), emptyMap())
        }
    }
}
