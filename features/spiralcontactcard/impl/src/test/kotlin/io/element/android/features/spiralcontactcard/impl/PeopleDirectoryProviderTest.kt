/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PeopleDirectoryProviderTest {
    private val me = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val olenaMobile = ContactMatch("l1", "key-olena", E164("+380501234567"), olena)
    private val ids = ContactCardIds(ContactCardSecret { ByteArray(32) { 4 } })
    private val provider = FakeContactCardProvider(
        book = mutableMapOf("key-olena" to BookContact(contactId = 1, rawContactIds = listOf(11))),
        names = mutableMapOf(1L to "Olena (mum)"),
    )
    private val sessions = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true)))
    private val store = FakeContactMatchStore(mapOf(me to listOf(olenaMobile)))
    private val persons = Uri.parse("content://md.spiral.test.peopledirectory/persons")

    @After
    fun tearDown() {
        PeopleDirectoryProvider.sourceOf = { error("not set") }
    }

    private suspend fun TestScope.directory(): PeopleDirectoryProvider {
        ContactCardMirror(
            provider = provider,
            people = CardPeople(provider, ids),
            labels = { CardLabels("a", "v", "m") },
            memory = FakeContactCardMemory(),
            sessionStore = sessions,
            store = store,
            dispatchers = testCoroutineDispatchers(),
            changes = {},
        ).mirrorNow()
        // The provider blocks its binder thread on the read: not on the test's scheduler, which that thread would be waiting for
        val unconfined = CoroutineDispatchers(io = Dispatchers.Unconfined, computation = Dispatchers.Unconfined, main = Dispatchers.Unconfined)
        val source = PeopleDirectorySource(provider, CardPeople(provider, ids), DefaultDirectoryAccounts(sessions), store, unconfined)
        PeopleDirectoryProvider.sourceOf = { source }
        return Robolectric.setupContentProvider(PeopleDirectoryProvider::class.java)
    }

    private fun subQuery(type: String, vararg values: String, packageName: String? = null) = Bundle().apply {
        putString(PeopleContractNames.QUERY_ARG_SELECTION_TYPE, type)
        putStringArray(PeopleContractNames.QUERY_ARG_SELECTION_VALUE, arrayOf(*values))
        packageName?.let { putString(PeopleContractNames.QUERY_ARG_PACKAGE, it) }
    }

    /** As `Persons.Query.Builder.build()` makes it. */
    private fun queryArgs(vararg subQueries: Bundle) = Bundle().apply {
        putParcelableArrayList(PeopleContractNames.QUERY_ARG_QUERIES, arrayListOf(*subQueries))
    }

    private fun Cursor.rows(): List<Map<String, String?>> = use {
        buildList { while (moveToNext()) add(columnNames.associateWith { column -> getString(getColumnIndexOrThrow(column)) }) }
    }

    @Test
    fun `a phone query answers the person with the book's name, reachable three ways, known, and no photo`() = runTest {
        val directory = directory()
        val packageName = directory.context!!.packageName
        val ownNumber = subQuery(PeopleContractNames.SELECTION_TYPE_PHONE, "+380501234567", packageName = packageName)
        val rows = directory.query(persons, null, queryArgs(ownNumber), null)!!.rows()
        assertThat(rows).containsExactly(
            mapOf(
                PeopleContractNames.LOOKUP_KEY to ids.of(me, olena, olenaMobile.number),
                PeopleContractNames.DISPLAY_NAME to "Olena (mum)",
                PeopleContractNames.PHOTO_URI to null,
                PeopleContractNames.CAPABILITY to "7",
                PeopleContractNames.IS_KNOWN to "1",
                PeopleContractNames.QUERY_ARG_SELECTION_TYPE to PeopleContractNames.SELECTION_TYPE_PHONE,
                PeopleContractNames.QUERY_ARG_SELECTION_VALUE to "+380501234567",
            )
        )
        // Nothing of Spiral's own: no MXID, no server
        assertThat(rows.single().values.joinToString()).doesNotContain("spiral.md")
    }

    @Test
    fun `the columns asked for are the ones answered`() = runTest {
        val columns = arrayOf(PeopleContractNames.DISPLAY_NAME, PeopleContractNames.PHOTO_URI, "data1")
        val cursor = directory().query(persons, columns, queryArgs(subQuery(PeopleContractNames.SELECTION_TYPE_PHONE, "+380501234567")), null)!!
        assertThat(cursor.columnNames.toList()).containsExactlyElementsIn(columns).inOrder()
        assertThat(cursor.rows()).containsExactly(
            mapOf(PeopleContractNames.DISPLAY_NAME to "Olena (mum)", PeopleContractNames.PHOTO_URI to null, "data1" to null),
        )
    }

    @Test
    fun `a sub-query meant for another directory, an unknown number or no sub-query answers nobody`() = runTest {
        val directory = directory()
        listOf(
            queryArgs(subQuery(PeopleContractNames.SELECTION_TYPE_PHONE, "+380501234567", packageName = "com.other.voip")),
            queryArgs(subQuery(PeopleContractNames.SELECTION_TYPE_PHONE, "+380509999999")),
            queryArgs(),
            null,
        ).forEach { args ->
            assertThat(directory.query(persons, null, args, null)!!.count).isEqualTo(0)
        }
        assertThat(directory.query(persons, null, null, null, null)!!.count).isEqualTo(0)
    }

    @Test
    fun `groups are none of Spiral's, and any other path is not served`() = runTest {
        val directory = directory()
        val args = queryArgs(subQuery(PeopleContractNames.SELECTION_TYPE_LOOKUP_KEY, "anything"))
        assertThat(directory.query(Uri.parse("content://md.spiral.test.peopledirectory/groups"), null, args, null)!!.count).isEqualTo(0)
        assertThat(directory.query(Uri.parse("content://md.spiral.test.peopledirectory/persons/1"), null, args, null)).isNull()
    }

    @Test
    fun `a directory that could not be read answers no cursor, not nobody`() = runTest {
        val directory = directory()
        provider.failRows = true
        assertThat(directory.query(persons, null, queryArgs(subQuery(PeopleContractNames.SELECTION_TYPE_PHONE, "+380501234567")), null)).isNull()
    }

    @Test
    fun `the person goes when the match goes`() = runTest {
        val directory = directory()
        val args = queryArgs(subQuery(PeopleContractNames.SELECTION_TYPE_PHONE, "+380501234567"))
        assertThat(directory.query(persons, null, args, null)!!.count).isEqualTo(1)
        store.update(me, store.generation(me)) { emptyList() }
        assertThat(directory.query(persons, null, args, null)!!.count).isEqualTo(0)
    }

    @Test
    fun `nothing can be written to it`() = runTest {
        val directory = directory()
        assertThat(directory.insert(persons, null)).isNull()
        assertThat(directory.update(persons, null, null, null)).isEqualTo(0)
        assertThat(directory.delete(persons, null, null)).isEqualTo(0)
    }
}
