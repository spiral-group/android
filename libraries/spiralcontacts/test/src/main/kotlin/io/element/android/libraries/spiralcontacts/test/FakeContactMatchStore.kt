/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.test

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.LastRound
import io.element.android.libraries.spiralcontacts.api.StoredContacts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The store in memory. [failReads] makes every read fail, as an unreadable file does; [failWrites] every write. */
class FakeContactMatchStore(
    initial: Map<SessionId, List<ContactMatch>> = emptyMap(),
    var failReads: Boolean = false,
    var failWrites: Boolean = false,
) : ContactMatchStore {
    private val state = MutableStateFlow(initial.mapValues { (_, matches) -> StoredContacts(matches, cursor = null, memory = null) })
    private val generations = HashMap<SessionId, Long>()

    /** Every [clear], in order. */
    val cleared = mutableListOf<SessionId>()

    /** What the store holds, bypassing [failReads]. */
    fun current(sessionId: SessionId): List<ContactMatch> = held(sessionId).matches

    /** All it holds, bypassing [failReads]. */
    fun held(sessionId: SessionId): StoredContacts = state.value[sessionId] ?: StoredContacts.NONE

    override fun observe(sessionId: SessionId): Flow<Result<List<ContactMatch>>> =
        state.map { it[sessionId]?.matches.orEmpty() }.distinctUntilChanged().map { read(it) }

    override suspend fun stored(sessionId: SessionId): Result<StoredContacts> = read(held(sessionId))

    override suspend fun all(sessionId: SessionId): Result<List<ContactMatch>> = read(current(sessionId))

    override suspend fun forUser(sessionId: SessionId, userId: UserId): Result<List<ContactMatch>> =
        all(sessionId).map { matches -> matches.filter { it.userId == userId } }

    override suspend fun byLocalId(sessionId: SessionId, localId: String): Result<ContactMatch?> =
        all(sessionId).map { matches -> matches.firstOrNull { it.localId == localId } }

    override suspend fun generation(sessionId: SessionId): Long = generations.getOrDefault(sessionId, 0L)

    override suspend fun update(sessionId: SessionId, generation: Long, transform: (List<ContactMatch>) -> List<ContactMatch>): Boolean =
        replace(sessionId, generation) { it.copy(matches = transform(it.matches)) }

    override suspend fun write(
        sessionId: SessionId,
        generation: Long,
        cursor: String?,
        memory: String,
        lastRound: LastRound?,
        transform: (List<ContactMatch>) -> List<ContactMatch>,
    ): Boolean = replace(sessionId, generation) { StoredContacts(transform(it.matches), cursor, memory, lastRound ?: it.lastRound) }

    override suspend fun remember(sessionId: SessionId, generation: Long, memory: String?, lastRound: LastRound?): Boolean =
        replace(sessionId, generation) { it.copy(memory = memory ?: it.memory, lastRound = lastRound ?: it.lastRound) }

    private suspend fun replace(sessionId: SessionId, generation: Long, transform: (StoredContacts) -> StoredContacts): Boolean {
        if (failWrites || generation != generation(sessionId)) return false
        val before = if (failReads) StoredContacts.NONE else held(sessionId)
        state.value = state.value + (sessionId to transform(before))
        return true
    }

    override suspend fun clear(sessionId: SessionId) {
        cleared += sessionId
        generations[sessionId] = generation(sessionId) + 1
        state.value = state.value - sessionId
    }

    override suspend fun retainOnly(sessionIds: Set<SessionId>) {
        state.value.keys.filter { it !in sessionIds }.forEach { clear(it) }
    }

    private fun <T> read(value: T): Result<T> = if (failReads) Result.failure(IllegalStateException("unreadable")) else Result.success(value)
}
