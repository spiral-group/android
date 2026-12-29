/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.flow.Flow

/**
 * A phone-book entry found on Spiral: the device's own number for that entry, never one the server sent.
 *
 * @property localId this device's id of the match, random and kept while the same entry, number and person still match: for places
 * other apps can read, such as the contact card's raw contact (T4), instead of the number or the MXID.
 * @property lookupKey the phone book's `LOOKUP_KEY` of the entry; its name and photo are read from the book when shown, not kept here.
 * @property number the entry's number in E.164.
 * @property userId the person on Spiral.
 */
data class ContactMatch(
    val localId: String,
    val lookupKey: String,
    val number: E164,
    val userId: UserId,
) {
    override fun toString(): String = "ContactMatch(…)"
}

/**
 * What the store holds of an account.
 *
 * @property matches who of the phone book was found.
 * @property cursor where a phone book of several days' lookups goes on: the hash of a contact's number.
 * @property memory what Rust keeps between two rounds, opaque. It holds a mark of every number in the phone book, and whoever has it can test
 * a number against them: it is as private as the phone book itself.
 * @property lastRound what the last round said to the person, a failure only where nothing else stood; null before one said anything.
 */
data class StoredContacts(val matches: List<ContactMatch>, val cursor: String?, val memory: String?, val lastRound: LastRound? = null) {
    /** Nothing at all is left, which no matches alone doesn't say. */
    val isEmpty: Boolean get() = this == NONE

    override fun toString(): String = "StoredContacts(${matches.size})"

    companion object {
        val NONE = StoredContacts(matches = emptyList(), cursor = null, memory = null)
    }
}

/**
 * The matches of each account, on this device only, encrypted with a Keystore key and gone at sign-out and account deletion
 * (DESIGNS/android/core-telecom-and-contacts.md § 6 T2). Written by [ContactMatcher] alone; the call log (T3) and the contact card
 * (T4) read it.
 *
 * Beside the matches it keeps the round's cursor, where the next one goes on: the hash of a contact's number, so it is never anywhere else
 * and goes with the matches, at a sign-out, with a refused token and when Rust empties the store. It may outlive its contact until the
 * next answered batch.
 *
 * Matches that can't be read (a broken Keystore entry, a damaged file) can never be read again: they are removed, and the account
 * goes on with none until its next refresh. Any other failure is a failure, never an empty list.
 */
interface ContactMatchStore {
    /** The account's matches, again after every change. */
    fun observe(sessionId: SessionId): Flow<Result<List<ContactMatch>>>

    /** Everything, for a round. */
    suspend fun stored(sessionId: SessionId): Result<StoredContacts>

    suspend fun all(sessionId: SessionId): Result<List<ContactMatch>>

    /** The numbers by which [userId] matched, e.g. for the call log's `tel:` of a direct chat with them. */
    suspend fun forUser(sessionId: SessionId, userId: UserId): Result<List<ContactMatch>>

    suspend fun byLocalId(sessionId: SessionId, localId: String): Result<ContactMatch?>

    /** Changes each time the account's matches are cleared: a write begun before is then refused. */
    suspend fun generation(sessionId: SessionId): Long

    /**
     * As [update], and [cursor], [memory] and [lastRound] take the place of those kept, in the same step: the end of a round.
     * A [lastRound] of null leaves the one kept, here and in [remember], and so does a [memory] of null there.
     */
    suspend fun write(
        sessionId: SessionId,
        generation: Long,
        cursor: String?,
        memory: String,
        lastRound: LastRound? = null,
        transform: (List<ContactMatch>) -> List<ContactMatch>,
    ): Boolean

    /**
     * Only [memory] and [lastRound] take the place of those kept, unless the account was cleared since [generation] was read: a round that
     * failed early.
     */
    suspend fun remember(sessionId: SessionId, generation: Long, memory: String?, lastRound: LastRound? = null): Boolean

    /**
     * Replaces the account's matches with what [transform] makes of them, unless they were cleared since [generation] was read. Everything
     * else stays.
     * An unreadable store is removed and transformed from empty; the next refresh fills it again.
     *
     * @return `false` when nothing was written: cleared meanwhile, or the write failed.
     */
    suspend fun update(sessionId: SessionId, generation: Long, transform: (List<ContactMatch>) -> List<ContactMatch>): Boolean

    /** Removes everything of the account, its key included. */
    suspend fun clear(sessionId: SessionId)

    /**
     * Removes everything of every account but [sessionIds], at the app's start: a sign-out in a process that never made this store
     * (a background one) leaves nothing behind for long.
     */
    suspend fun retainOnly(sessionIds: Set<SessionId>)
}
