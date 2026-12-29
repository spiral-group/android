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

class ContactCardMirrorTest {
    private val me = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val taras = UserId("@taras:spiral.md")
    private val olenaMobile = ContactMatch("l1", "key-olena", E164("+380501234567"), olena)
    private val olenaWork = ContactMatch("l2", "key-olena", E164("+380441234567"), olena)
    private val tarasMobile = ContactMatch("l3", "key-taras", E164("+380677654321"), taras)
    private val labels = CardLabels("Spiral audio call", "Spiral video call", "Message on Spiral")

    private fun book() = mutableMapOf(
        "key-olena" to BookContact(contactId = 1, rawContactIds = listOf(11)),
        "key-taras" to BookContact(contactId = 2, rawContactIds = listOf(21, 22)),
    )

    private val ids = ContactCardIds(ContactCardSecret { ByteArray(32) { 7 } })

    private fun TestScope.mirror(
        provider: FakeContactCardProvider,
        sessions: InMemorySessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true))),
        store: FakeContactMatchStore = FakeContactMatchStore(),
        words: () -> CardLabels = { labels },
        memory: FakeContactCardMemory = FakeContactCardMemory(),
        changes: ContactCardChanges = ContactCardChanges { this@ContactCardMirrorTest.changes++ },
    ) = ContactCardMirror(provider, CardPeople(provider, ids), ContactCardLabels { words() }, memory, sessions, store, testCoroutineDispatchers(), changes)

    /** How many times the People Directory was told of a change. */
    private var changes = 0

    private fun matches(vararg matches: ContactMatch) = Result.success(mapOf(me to matches.toList()))

    @Test
    fun `each matched person gets one row, kept together with their book contact`() = runTest {
        val provider = FakeContactCardProvider(book())
        mirror(provider).mirror(matches(olenaMobile, tarasMobile))
        assertThat(provider.hasAccount).isTrue()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L, 2L)
        assertThat(provider.keptTogether.values).containsExactly(listOf(11L), listOf(21L, 22L))
    }

    @Test
    fun `a person matched by two numbers of one contact gets one set of rows`() = runTest {
        val provider = FakeContactCardProvider(book())
        mirror(provider).mirror(matches(olenaMobile, olenaWork))
        assertThat(provider.rows).hasSize(1)
    }

    @Test
    fun `the source id names neither the person nor the number`() = runTest {
        val provider = FakeContactCardProvider(book())
        mirror(provider).mirror(matches(olenaMobile))
        val sourceId = provider.rows.single().sourceId!!
        assertThat(sourceId).doesNotContain("olena")
        assertThat(sourceId).doesNotContain("1234567")
        assertThat(sourceId).isNotEqualTo(olenaMobile.localId)
    }

    @Test
    fun `a match whose book contact is gone writes nothing, not a contact of its own`() = runTest {
        val provider = FakeContactCardProvider(book().apply { remove("key-taras") })
        mirror(provider).mirror(matches(tarasMobile))
        assertThat(provider.rows).isEmpty()
        assertThat(provider.hasAccount).isFalse()
    }

    @Test
    fun `a match that goes takes its rows, the others stay as they are`() = runTest {
        val provider = FakeContactCardProvider(book())
        val mirror = mirror(provider)
        mirror.mirror(matches(olenaMobile, tarasMobile))
        val olenaRow = provider.rows.first { it.contactId == 1L }
        mirror.mirror(matches(olenaMobile))
        assertThat(provider.rows).containsExactly(olenaRow)
    }

    @Test
    fun `the last match gone removes the account, so nothing is left in the phone's contacts`() = runTest {
        val provider = FakeContactCardProvider(book())
        val mirror = mirror(provider)
        mirror.mirror(matches(olenaMobile))
        mirror.mirror(matches())
        assertThat(provider.hasAccount).isFalse()
        assertThat(provider.rows).isEmpty()
    }

    @Test
    fun `phone lookup's next refresh, with a new local id and lookup key for the same entry, changes nothing`() = runTest {
        val provider = FakeContactCardProvider(book().apply { put("key-olena+spiral", getValue("key-olena")) })
        val mirror = mirror(provider)
        mirror.mirror(matches(olenaMobile))
        val applied = provider.applied
        // Joining the raw contact changed the book entry's lookup key; the matcher kept the match under a new local id
        mirror.mirror(matches(olenaMobile.copy(localId = "l9", lookupKey = "key-olena+spiral")))
        assertThat(provider.applied).isEqualTo(applied)
    }

    @Test
    fun `without the contacts permission the account goes, with every row`() = runTest {
        val provider = FakeContactCardProvider(book())
        val mirror = mirror(provider)
        mirror.mirror(matches(olenaMobile))
        provider.canWrite = false
        mirror.mirror(matches(olenaMobile))
        assertThat(provider.hasAccount).isFalse()
        assertThat(provider.rows).isEmpty()
    }

    @Test
    fun `matches that could not be read keep the card as it is`() = runTest {
        val provider = FakeContactCardProvider(book())
        val mirror = mirror(provider)
        mirror.mirror(matches(olenaMobile))
        mirror.mirror(Result.failure(IllegalStateException("unreadable")))
        assertThat(provider.hasAccount).isTrue()
        assertThat(provider.rows).hasSize(1)
    }

    @Test
    fun `a book that could not be read keeps the card as it is`() = runTest {
        val provider = FakeContactCardProvider(book())
        val mirror = mirror(provider)
        mirror.mirror(matches(olenaMobile))
        provider.failBook = true
        // Olena's book contact can't be told from a deleted one: her rows stay, and Taras's aren't written without his
        mirror.mirror(matches(tarasMobile))
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L)
    }

    @Test
    fun `rows that could not be read are not written over`() = runTest {
        val provider = FakeContactCardProvider(book())
        val mirror = mirror(provider)
        mirror.mirror(matches(olenaMobile))
        provider.failRows = true
        mirror.mirror(matches(olenaMobile, tarasMobile))
        assertThat(provider.rows).hasSize(1)
    }

    @Test
    fun `a row the provider left on its own is written again with its join`() = runTest {
        val provider = FakeContactCardProvider(book())
        val mirror = mirror(provider)
        mirror.mirror(matches(olenaMobile))
        val stray = provider.rows.single().copy(contactId = 99)
        provider.rows[0] = stray
        mirror.mirror(matches(olenaMobile))
        assertThat(provider.rows.single().contactId).isEqualTo(1L)
        assertThat(provider.rows).doesNotContain(stray)
    }

    @Test
    fun `another language writes the rows again in its words`() = runTest {
        val provider = FakeContactCardProvider(book())
        var words = labels
        val mirror = mirror(provider, words = { words })
        mirror.mirror(matches(olenaMobile))
        words = CardLabels("Аудіодзвінок Spiral", "Відеодзвінок Spiral", "Написати в Spiral")
        mirror.mirror(matches(olenaMobile))
        assertThat(provider.rows.single().labels).isEqualTo(words.fingerprint)
    }

    @Test
    fun `read now, only accounts signed in with a valid token are written`() = runTest {
        val lost = SessionId("@lost:spiral.md")
        val provider = FakeContactCardProvider(book())
        val sessions = InMemorySessionStore(
            listOf(aSessionData(sessionId = me.value, isTokenValid = true), aSessionData(sessionId = lost.value, isTokenValid = false)),
        )
        val store = FakeContactMatchStore(mapOf(me to listOf(olenaMobile), lost to listOf(tarasMobile)))
        mirror(provider, sessions, store).mirrorNow()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L)
    }

    @Test
    fun `read now with no one signed in, the account goes`() = runTest {
        val provider = FakeContactCardProvider(book())
        val store = FakeContactMatchStore(mapOf(me to listOf(olenaMobile)))
        mirror(provider, store = store).mirror(matches(olenaMobile))
        mirror(provider, InMemorySessionStore(), store).mirrorNow()
        assertThat(provider.hasAccount).isFalse()
    }

    @Test
    fun `an account the person removed in settings is not added back while phone lookup stays on`() = runTest {
        val provider = FakeContactCardProvider(book())
        val memory = FakeContactCardMemory()
        mirror(provider, memory = memory).mirror(matches(olenaMobile))
        provider.removedInSettings()
        mirror(provider, memory = memory).mirror(matches(olenaMobile, tarasMobile))
        assertThat(provider.hasAccount).isFalse()
        assertThat(provider.rows).isEmpty()
        assertThat(provider.applied).isEqualTo(1)
    }

    @Test
    fun `phone lookup turned off and on again brings the card back`() = runTest {
        val provider = FakeContactCardProvider(book())
        val memory = FakeContactCardMemory()
        mirror(provider, memory = memory).mirror(matches(olenaMobile))
        provider.removedInSettings()
        mirror(provider, memory = memory).mirror(matches(olenaMobile))
        // Off: phone lookup empties the account's matches
        mirror(provider, memory = memory).mirror(matches())
        mirror(provider, memory = memory).mirror(matches(olenaMobile))
        assertThat(provider.hasAccount).isTrue()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L)
    }

    @Test
    fun `the app's own removal is not taken for the person's`() = runTest {
        val provider = FakeContactCardProvider(book())
        val memory = FakeContactCardMemory()
        mirror(provider, memory = memory).mirror(matches(olenaMobile))
        // The last match gone: the app removes the account itself
        mirror(provider, memory = memory).mirror(matches())
        mirror(provider, memory = memory).mirror(matches(tarasMobile))
        assertThat(provider.hasAccount).isTrue()
        assertThat(memory.declined).isEmpty()
    }

    @Test
    fun `one person and number in two book entries keeps the same one, whatever the order`() = runTest {
        val twoEntries = mutableMapOf(
            "key-a" to BookContact(contactId = 5, rawContactIds = listOf(51)),
            "key-b" to BookContact(contactId = 3, rawContactIds = listOf(31)),
        )
        val inA = olenaMobile.copy(localId = "a", lookupKey = "key-a")
        val inB = olenaMobile.copy(localId = "b", lookupKey = "key-b")
        val first = FakeContactCardProvider(twoEntries.toMutableMap())
        mirror(first).mirror(matches(inA, inB))
        val second = FakeContactCardProvider(twoEntries.toMutableMap())
        mirror(second).mirror(matches(inB, inA))
        assertThat(first.rows.map { it.contactId }).containsExactly(3L)
        assertThat(second.rows.map { it.contactId }).containsExactly(3L)
    }

    @Test
    fun `the People Directory is told when the card's people change, and only then`() = runTest {
        val provider = FakeContactCardProvider(book())
        val memory = FakeContactCardMemory()
        mirror(provider, memory = memory).mirror(matches(olenaMobile))
        assertThat(changes).isEqualTo(1)
        // Nothing changed
        mirror(provider, memory = memory).mirror(matches(olenaMobile))
        assertThat(changes).isEqualTo(1)
        // A match gone
        mirror(provider, memory = memory).mirror(matches(olenaMobile, tarasMobile))
        mirror(provider, memory = memory).mirror(matches(tarasMobile))
        assertThat(changes).isEqualTo(3)
        // The account removed in the phone's settings
        provider.removedInSettings()
        mirror(provider, memory = memory).mirror(matches(tarasMobile))
        assertThat(changes).isEqualTo(4)
        // Phone lookup off, then on: written again
        mirror(provider, memory = memory).mirror(matches())
        mirror(provider, memory = memory).mirror(matches(tarasMobile))
        assertThat(changes).isEqualTo(5)
        // Signed out: the account goes
        mirror(provider, memory = memory).mirror(Result.success(emptyMap()))
        assertThat(changes).isEqualTo(6)
    }

    @Test
    fun `nothing written, the People Directory is told nothing`() = runTest {
        val provider = FakeContactCardProvider(book())
        provider.canWrite = false
        mirror(provider).mirror(matches(olenaMobile))
        assertThat(changes).isEqualTo(0)
    }
}
