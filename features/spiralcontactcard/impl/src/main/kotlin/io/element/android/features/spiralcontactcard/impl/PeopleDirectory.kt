/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.E164
import kotlinx.coroutines.withContext

/**
 * A person of Spiral's People Directory (T5): one of the contact card's people (T4), as the system may show them.
 *
 * @property lookupKey the card's raw contact's `SOURCE_ID` ([ContactCardIds]): neither the MXID nor the number.
 * @property displayName the book's own name of the contact the card joined; never a name the server sent.
 * @property sessionId the account that matched them: for an interaction only, never in a row.
 * @property userId who they are on Spiral: for an interaction only, never in a row.
 * @property numbers the book's numbers by which they matched, in E.164.
 */
data class DirectoryPerson(
    val lookupKey: String,
    val displayName: String,
    val sessionId: SessionId,
    val userId: UserId,
    val numbers: Set<E164>,
) {
    override fun toString(): String = "DirectoryPerson(…)"
}

/** One of the sub-queries the system sends: a selection type and its values. */
data class DirectorySubQuery(val selectionType: String?, val values: List<String>) {
    override fun toString(): String = "DirectorySubQuery($selectionType, ${values.size})"
}

/** A row of the answer: the person and the sub-query value they answer, which the system files them under. */
data class DirectoryRow(val person: DirectoryPerson, val selectionType: String, val selectionValue: String) {
    override fun toString(): String = "DirectoryRow($selectionType)"
}

/**
 * Spiral's answer to the system's sub-queries: by phone, the people matched by that number; by lookup key, the person of that key.
 * Any other selection (an email, a group) has no person of Spiral's. A value that isn't E.164 matches nobody: the system sends
 * normalised numbers.
 */
fun answerDirectory(queries: List<DirectorySubQuery>, people: List<DirectoryPerson>): List<DirectoryRow> = queries.flatMap { query ->
    query.values.distinct().flatMap { value ->
        when (query.selectionType) {
            PeopleContractNames.SELECTION_TYPE_PHONE -> {
                val number = E164(value)
                people.filter { number in it.numbers }
            }
            PeopleContractNames.SELECTION_TYPE_LOOKUP_KEY -> people.filter { it.lookupKey == value }
            else -> emptyList()
        }.map { DirectoryRow(it, query.selectionType!!, value) }
    }
}

/**
 * The directory's people: exactly the contact card's (T4), read at each query. A person is listed while the card holds their row, for
 * an account signed in with a valid token whose matches still have them; so whatever takes the card's rows away (a sign-out, the
 * account's deletion, its number removed, a refused token, the contacts permission revoked, the account removed in the phone's settings,
 * the book contact gone) takes them out of the directory too, and nothing is listed that the card doesn't show.
 *
 * A read that failed is a failure, never an empty directory: the system then keeps what it had.
 */
@Inject
class PeopleDirectorySource(
    private val provider: ContactCardProvider,
    private val people: CardPeople,
    private val accounts: DirectoryAccounts,
    private val store: ContactMatchStore,
    private val dispatchers: CoroutineDispatchers,
) {
    suspend fun people(): Result<List<DirectoryPerson>> = withContext(dispatchers.io) {
        runCatchingExceptions { read() }
    }

    private suspend fun read(): List<DirectoryPerson> {
        if (!provider.canWrite() || !provider.hasAccount()) return emptyList()
        val sessions = accounts.signedIn()
        if (sessions.isEmpty()) return emptyList()
        val all = sessions.associateWith { store.all(it).getOrThrow() }
        val onCard = provider.rows().getOrThrow()
            .mapNotNull { row -> row.sourceId?.let { sourceId -> row.contactId?.let { sourceId to it } } }
            .toMap()
        val cardPeople = people.of(all) ?: error("The book could not be read")
        val names = HashMap<Long, String?>()
        return cardPeople
            .filter { onCard[it.entry.sourceId] == it.entry.contactId }
            .mapNotNull { person ->
                val contactId = person.entry.contactId
                val name = if (contactId in names) names[contactId] else provider.displayName(contactId).getOrThrow().also { names[contactId] = it }
                name?.let { DirectoryPerson(person.entry.sourceId, it, person.sessionId, person.userId, person.numbers) }
            }
    }
}

/** The accounts whose people the directory lists. */
fun interface DirectoryAccounts {
    suspend fun signedIn(): List<SessionId>
}

/** The accounts signed in with a valid token, as the card's ([ContactCardStartupHook]). */
@ContributesBinding(AppScope::class)
class DefaultDirectoryAccounts(private val sessionStore: SessionStore) : DirectoryAccounts {
    override suspend fun signedIn(): List<SessionId> =
        sessionStore.getAllSessions().filter { it.isTokenValid }.map { SessionId(it.userId) }.distinct()
}
