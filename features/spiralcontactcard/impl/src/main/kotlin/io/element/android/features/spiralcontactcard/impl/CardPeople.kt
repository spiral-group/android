/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import dev.zacsweers.metro.Inject
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import timber.log.Timber

/**
 * One person on the card: the raw contact the card writes for them, and who and which matched numbers it stands for. Read by the
 * card's mirror (the entry) and by the People Directory (T5: the person and the numbers), so that both show the same people.
 */
data class CardPerson(val entry: CardEntry, val sessionId: SessionId, val userId: UserId, val numbers: Set<E164>) {
    override fun toString(): String = "CardPerson(…)"
}

/**
 * Which people the card holds for the given matches: one per person matched in one book contact, and none for a match whose book
 * contact is gone (a raw contact is never written without the book contact it joins, or it would show as a contact of its own).
 */
@Inject
class CardPeople(
    private val provider: ContactCardProvider,
    private val ids: ContactCardIds,
) {
    /** @return the people, or `null` when the book could not be read. */
    suspend fun of(all: Map<SessionId, List<ContactMatch>>): List<CardPerson>? {
        val books = HashMap<String, BookContact?>()
        val groups = LinkedHashMap<Triple<Long, SessionId, String>, Pair<BookContact, MutableList<ContactMatch>>>()
        all.forEach { (sessionId, matches) ->
            matches.forEach { match ->
                val book = if (match.lookupKey in books) {
                    books[match.lookupKey]
                } else {
                    provider.bookContact(match.lookupKey).getOrElse {
                        Timber.w("Contact card kept: the book could not be read")
                        return null
                    }.also { books[match.lookupKey] = it }
                }
                if (book != null) {
                    groups.getOrPut(Triple(book.contactId, sessionId, match.userId.value)) { book to mutableListOf() }.second += match
                }
            }
        }
        return groups.map { (key, value) ->
            val (book, matches) = value
            val first = matches.minBy { it.number.value }
            CardPerson(
                entry = CardEntry(ids.of(key.second, first.userId, first.number), book.contactId, book.rawContactIds),
                sessionId = key.second,
                userId = first.userId,
                numbers = matches.mapTo(LinkedHashSet()) { it.number },
            )
        }
            // One person and number in two book entries: one raw contact, on the same entry whatever order the matches come in
            .groupBy { it.entry.sourceId }
            .map { (_, same) -> same.minBy { it.entry.contactId }.copy(numbers = same.flatMapTo(LinkedHashSet()) { it.numbers }) }
    }
}
