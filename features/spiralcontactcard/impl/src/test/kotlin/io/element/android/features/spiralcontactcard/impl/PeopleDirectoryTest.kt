/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PeopleDirectoryTest {
    private val me = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val taras = UserId("@taras:spiral.md")
    private val olenaMobile = ContactMatch("l1", "key-olena", E164("+380501234567"), olena)
    private val olenaWork = ContactMatch("l2", "key-olena", E164("+380441234567"), olena)
    private val tarasMobile = ContactMatch("l3", "key-taras", E164("+380677654321"), taras)
    private val ids = ContactCardIds(ContactCardSecret { ByteArray(32) { 9 } })
    private val labels = CardLabels("Spiral audio call", "Spiral video call", "Message on Spiral")

    private val provider = FakeContactCardProvider(
        book = mutableMapOf(
            "key-olena" to BookContact(contactId = 1, rawContactIds = listOf(11)),
            "key-taras" to BookContact(contactId = 2, rawContactIds = listOf(21)),
        ),
        // As the person wrote them in their book; the server's names are never read
        names = mutableMapOf(1L to "Olena (mum)", 2L to "Taras Shevchenko"),
    )
    private val sessions = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true)))
    private val store = FakeContactMatchStore(mapOf(me to listOf(olenaMobile, olenaWork, tarasMobile)))

    private fun TestScope.source() =
        PeopleDirectorySource(provider, CardPeople(provider, ids), DefaultDirectoryAccounts(sessions), store, testCoroutineDispatchers())

    /** The card as T4's mirror writes it from the store. */
    private suspend fun TestScope.mirrorCard() =
        ContactCardMirror(provider, CardPeople(provider, ids), { labels }, FakeContactCardMemory(), sessions, store, testCoroutineDispatchers(), {})
            .mirrorNow()

    private fun phone(vararg values: String) = DirectorySubQuery(PeopleContractNames.SELECTION_TYPE_PHONE, values.toList())

    private suspend fun TestScope.people() = source().people().getOrThrow()

    @Test
    fun `the directory lists the card's people under the book's own names`() = runTest {
        mirrorCard()
        val people = people()
        assertThat(people.map { it.displayName }).containsExactly("Olena (mum)", "Taras Shevchenko")
        assertThat(people.first { it.userId == olena }.numbers).containsExactly(olenaMobile.number, olenaWork.number)
        // The key is the card's raw contact's, which names neither the person nor the number
        assertThat(people.map { it.lookupKey }).containsExactlyElementsIn(provider.rows.map { it.sourceId })
    }

    @Test
    fun `a phone query finds the person by any number they matched by, and only by those`() = runTest {
        mirrorCard()
        val people = people()
        val rows = answerDirectory(listOf(phone("+380441234567", "+380501234567", "+380509999999")), people)
        assertThat(rows.map { it.person.displayName }).containsExactly("Olena (mum)", "Olena (mum)")
        assertThat(rows.map { it.selectionValue }).containsExactly("+380441234567", "+380501234567")
        assertThat(rows.map { it.selectionType }.toSet()).containsExactly(PeopleContractNames.SELECTION_TYPE_PHONE)
    }

    @Test
    fun `a lookup query finds the person of that key`() = runTest {
        mirrorCard()
        val people = people()
        val taras = people.first { it.userId == taras }
        val rows = answerDirectory(listOf(DirectorySubQuery(PeopleContractNames.SELECTION_TYPE_LOOKUP_KEY, listOf(taras.lookupKey, "other"))), people)
        assertThat(rows.map { it.person }).containsExactly(taras)
    }

    @Test
    fun `an email, a group, an unknown selection or a number not in E164 finds nobody`() = runTest {
        mirrorCard()
        val people = people()
        val rows = answerDirectory(
            listOf(
                DirectorySubQuery("selection-type-email", listOf("olena@example.com")),
                DirectorySubQuery("selection-type-group-lookup-key", listOf(people.first().lookupKey)),
                DirectorySubQuery(null, listOf("+380501234567")),
                // The MXID is never a key
                DirectorySubQuery(PeopleContractNames.SELECTION_TYPE_LOOKUP_KEY, listOf(olena.value)),
                phone("0501234567", "380501234567"),
            ),
            people,
        )
        assertThat(rows).isEmpty()
    }

    @Test
    fun `a person whose match is gone leaves the directory, even before the card is written again`() = runTest {
        mirrorCard()
        store.update(me, store.generation(me)) { matches -> matches.filterNot { it.userId == olena } }
        assertThat(people().map { it.userId }).containsExactly(taras)
        mirrorCard()
        assertThat(people().map { it.userId }).containsExactly(taras)
    }

    @Test
    fun `matches emptied empty the directory`() = runTest {
        mirrorCard()
        store.update(me, store.generation(me)) { emptyList() }
        assertThat(people()).isEmpty()
    }

    @Test
    fun `a signed-out account, or one whose token was refused, lists nobody`() = runTest {
        mirrorCard()
        sessions.updateData(aSessionData(sessionId = me.value, isTokenValid = false))
        assertThat(people()).isEmpty()
        sessions.removeSession(me.value)
        assertThat(people()).isEmpty()
    }

    @Test
    fun `without the contacts permission, nobody`() = runTest {
        mirrorCard()
        provider.canWrite = false
        assertThat(people()).isEmpty()
    }

    @Test
    fun `the account removed in the phone's settings takes everyone out`() = runTest {
        mirrorCard()
        provider.removedInSettings()
        assertThat(people()).isEmpty()
    }

    @Test
    fun `a person the card has no row for is not listed`() = runTest {
        // Matched, but the card hasn't been written yet (or was refused)
        assertThat(people()).isEmpty()
        mirrorCard()
        provider.rows.removeAll { it.contactId == 2L }
        assertThat(people().map { it.userId }).containsExactly(olena)
    }

    @Test
    fun `a book contact gone, or with no name, is not listed`() = runTest {
        mirrorCard()
        provider.names.remove(1L)
        assertThat(people().map { it.userId }).containsExactly(taras)
        provider.book.remove("key-taras")
        assertThat(people()).isEmpty()
    }

    @Test
    fun `a read that failed is a failure, not an empty directory`() = runTest {
        mirrorCard()
        provider.failRows = true
        assertThat(source().people().isFailure).isTrue()
        provider.failRows = false
        provider.failBook = true
        assertThat(source().people().isFailure).isTrue()
        provider.failBook = false
        provider.failNames = true
        assertThat(source().people().isFailure).isTrue()
        provider.failNames = false
        store.failReads = true
        assertThat(source().people().isFailure).isTrue()
    }

    @Test
    fun `a row, a person and a sub-query never print a number, a name or an MXID`() = runTest {
        mirrorCard()
        val people = source().people().getOrThrow()
        val query = DirectorySubQuery(PeopleContractNames.SELECTION_TYPE_PHONE, listOf("+380501234567"))
        val rows = answerDirectory(listOf(query), people)
        assertThat(rows).isNotEmpty()
        val printed = "$rows $people $query"
        listOf("+380", "Olena", "olena", "spiral.md").forEach { assertThat(printed).doesNotContain(it) }
    }
}
