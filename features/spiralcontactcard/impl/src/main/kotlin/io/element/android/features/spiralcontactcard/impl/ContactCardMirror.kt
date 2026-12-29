/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Makes the card hold exactly the matches of the signed-in accounts (core-telecom-and-contacts.md § 4): one raw contact per person
 * matched in a book contact, kept together with it. Nothing is fetched: the matches are phone lookup's, made on the device from the
 * person's own book, never from anything the server sent alone.
 *
 * - No match left (sign-out, account deletion, its number removed, the last match gone): the account goes, and every row with it.
 * - No contacts permission: the same, seen at the next start or change.
 * - The account removed by the person in the phone's settings: the Spiral accounts whose rows it held are kept off the card until
 *   phone lookup empties their matches (its number removed, or signed out) and finds them again (operator, T4 review).
 * - A book contact gone: its rows go; a raw contact is never written without the book contact it joins, or it would show as a
 *   contact of its own.
 * - A read that failed (the store, the book, the rows) changes nothing: a failure is never "nothing there".
 *
 * Logs carry counts only.
 */
@SingleIn(AppScope::class)
@Inject
class ContactCardMirror(
    private val provider: ContactCardProvider,
    private val people: CardPeople,
    private val labels: ContactCardLabels,
    private val memory: ContactCardMemory,
    private val sessionStore: SessionStore,
    private val store: ContactMatchStore,
    private val dispatchers: CoroutineDispatchers,
    private val changes: ContactCardChanges,
) {
    private val mutex = Mutex()

    /** The matches of the accounts signed in now, read once: for the sync adapter and the debug hook. */
    suspend fun mirrorNow() = mirror(currentMatches())

    /** @param matches each signed-in account's matches, or the failure of reading one of them. */
    suspend fun mirror(matches: Result<Map<SessionId, List<ContactMatch>>>) = pass(matches, tellAfter = false)

    /**
     * As [mirror], after a change in the phone's contacts ([ContactCardStartupHook]): then the People Directory is told again even when
     * the card's rows needed nothing, since it serves the book's name itself (a renamed contact). It skips a notice it already gave.
     * A pass that couldn't read what it needs tells nothing.
     */
    suspend fun mirrorAfterBookChange(matches: Result<Map<SessionId, List<ContactMatch>>>) = pass(matches, tellAfter = true)

    private suspend fun pass(matches: Result<Map<SessionId, List<ContactMatch>>>, tellAfter: Boolean) = mutex.withLock {
        withContext(dispatchers.io) {
            runCatchingExceptions {
                if (mirrorLocked(matches) && tellAfter) changes.changed()
            }
                .onFailure { Timber.w("The contact card could not be mirrored: ${it.javaClass.simpleName}") }
        }
        Unit
    }

    /** @return whether the card is now as the matches and the book say: `false` when a read or the write failed. */
    private suspend fun mirrorLocked(matches: Result<Map<SessionId, List<ContactMatch>>>): Boolean {
        if (!provider.canWrite()) {
            return !provider.hasAccount() || removeAll("no contacts permission")
        }
        val all = matches.getOrElse {
            Timber.w("Contact card kept: the matches could not be read")
            return false
        }
        val desired = people.of(honourRemoval(all))?.map { it.entry } ?: return false
        if (desired.isEmpty()) {
            return !provider.hasAccount() || removeAll("no matches")
        }
        val rows = provider.rows().getOrElse {
            Timber.w("Contact card kept: its rows could not be read")
            return false
        }
        val current = labels.current()
        val plan = planCard(desired, rows, current)
        if (plan.isEmpty) {
            memory.accountWritten = provider.hasAccount()
            return true
        }
        return provider.apply(plan, current)
            .onSuccess {
                memory.accountWritten = true
                Timber.i("Contact card: ${plan.add.size} written, ${plan.remove.size} removed, ${desired.size} in all")
                changes.changed()
            }
            .onFailure { Timber.w("Contact card could not be written: ${it.javaClass.simpleName}") }
            .isSuccess
    }

    /**
     * Whether the card has anyone to follow in the phone's contacts: the contacts permission, and an account signed in with matches
     * that the person hasn't kept off the card by removing Spiral's account in the phone's settings. Read without the pass's lock, as
     * the next pass would judge it; matches whose book contacts are all gone still count, so that a contact restored in the book brings
     * its card back.
     */
    fun follows(matches: Result<Map<SessionId, List<ContactMatch>>>): Boolean {
        if (!provider.canWrite()) return false
        val all = matches.getOrNull() ?: return false
        val keptOff = keptOff(all, removedNow = memory.accountWritten && !provider.hasAccount())
        return all.any { (sessionId, list) -> list.isNotEmpty() && sessionId !in keptOff }
    }

    /**
     * The matches of the Spiral accounts whose card the person has not removed. An account the app wrote and did not remove, gone
     * now, was removed by the person: every account with matches is kept off from then on. That lasts until the account's matches are
     * empty, as phone lookup leaves them when turned off or at sign-out; found again after that, they show.
     */
    private suspend fun honourRemoval(all: Map<SessionId, List<ContactMatch>>): Map<SessionId, List<ContactMatch>> {
        val removedNow = memory.accountWritten && !provider.hasAccount()
        val kept = keptOff(all, removedNow)
        if (removedNow) {
            memory.accountWritten = false
            Timber.i("Contact card removed in the phone's settings: kept off")
            changes.changed()
        }
        if (kept != memory.declined) memory.declined = kept
        return all.filterKeys { it !in kept }
    }

    /** The accounts kept off the card: those declined before, and every account with matches when the removal is seen [removedNow]. */
    private fun keptOff(all: Map<SessionId, List<ContactMatch>>, removedNow: Boolean): Set<SessionId> {
        val declined = if (removedNow) memory.declined + all.filterValues { it.isNotEmpty() }.keys else memory.declined
        return declined.filterTo(HashSet()) { all[it].orEmpty().isNotEmpty() }
    }

    private suspend fun removeAll(reason: String): Boolean = provider.removeAccount()
        .onSuccess {
            memory.accountWritten = false
            Timber.i("Contact card removed: $reason")
            changes.changed()
        }
        .onFailure { Timber.w("Contact card could not be removed: ${it.javaClass.simpleName}") }
        .isSuccess

    private suspend fun currentMatches(): Result<Map<SessionId, List<ContactMatch>>> = runCatchingExceptions {
        sessionStore.getAllSessions().filter { it.isTokenValid }.associate { session ->
            val sessionId = SessionId(session.userId)
            sessionId to store.all(sessionId).getOrThrow()
        }
    }
}

/**
 * Told after each change of the card's people: rows written or removed, the account removed by the app or found removed in the
 * phone's settings. The People Directory (T5) asks the system to read Spiral's people again.
 */
fun interface ContactCardChanges {
    suspend fun changed()
}

/** The rows' words now. */
fun interface ContactCardLabels {
    fun current(): CardLabels
}
