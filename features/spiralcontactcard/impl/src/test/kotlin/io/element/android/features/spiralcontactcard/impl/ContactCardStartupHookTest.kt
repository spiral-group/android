/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.spiralcontactcard.impl

import android.app.Activity
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.libraries.spiralcontacts.test.FakePhoneBookChanges
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration.Companion.milliseconds

@RunWith(RobolectricTestRunner::class)
class ContactCardStartupHookTest {
    private val me = SessionId("@me:spiral.md")
    private val olena = ContactMatch("l1", "key-olena", E164("+380501234567"), UserId("@olena:spiral.md"))
    private val taras = ContactMatch("l2", "key-taras", E164("+380677654321"), UserId("@taras:spiral.md"))
    private val labels = CardLabels("Spiral audio call", "Spiral video call", "Message on Spiral")
    private val provider = FakeContactCardProvider(
        mutableMapOf("key-olena" to BookContact(1, listOf(11)), "key-taras" to BookContact(2, listOf(21))),
    )
    private val store = FakeContactMatchStore(mapOf(me to listOf(olena, taras)))
    private val sessions = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true)))
    private val memory = FakeContactCardMemory()
    private val phoneBook = FakePhoneBookChanges()

    /** How many times the People Directory was asked to tell the system again. */
    private var told = 0
    private val changes = ContactCardChanges { told++ }

    private suspend fun TestScope.start() {
        val mirror = ContactCardMirror(
            provider,
            CardPeople(provider, ContactCardIds(ContactCardSecret { ByteArray(32) })),
            ContactCardLabels { labels },
            memory,
            sessions,
            store,
            testCoroutineDispatchers(),
            changes,
        )
        val hook = ContactCardStartupHook(backgroundScope, DefaultCardAccounts(sessions), store, mirror, phoneBook)
        hook.onAppStartup(Robolectric.buildActivity(Activity::class.java).get())
        runCurrent()
    }

    @Test
    fun `the card follows the matches as they change`() = runTest {
        start()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L, 2L)
        store.update(me, store.generation(me)) { listOf(olena) }
        runCurrent()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L)
    }

    @Test
    fun `an account the person removed in settings stays removed until phone lookup is turned off and on again`() = runTest {
        start()
        provider.removedInSettings()
        // Phone lookup's next refresh, the same people found again
        store.update(me, store.generation(me)) { listOf(olena, taras) }
        runCurrent()
        assertThat(provider.hasAccount).isFalse()
        assertThat(provider.rows).isEmpty()
        // A new process: what was removed stays removed
        start()
        assertThat(provider.hasAccount).isFalse()
        // Off, then on again
        store.clear(me)
        runCurrent()
        store.update(me, store.generation(me)) { listOf(olena) }
        runCurrent()
        assertThat(provider.hasAccount).isTrue()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L)
    }

    @Test
    fun `a sign-out or an account's deletion leaves nothing in the phone's contacts`() = runTest {
        start()
        assertThat(provider.hasAccount).isTrue()
        // Both end in the session's removal; the match store clears itself on it
        store.clear(me)
        sessions.removeSession(me.value)
        runCurrent()
        assertThat(provider.hasAccount).isFalse()
        assertThat(provider.rows).isEmpty()
    }

    @Test
    fun `phone lookup turned off empties the store, and the card with it`() = runTest {
        start()
        // The matcher's answer to «no number / may not look up / unavailable / no permission» is an emptied store
        store.clear(me)
        runCurrent()
        assertThat(provider.hasAccount).isFalse()
    }

    @Test
    fun `an account signed out from another device loses its rows at once`() = runTest {
        start()
        sessions.updateData(aSessionData(sessionId = me.value, isTokenValid = false))
        runCurrent()
        assertThat(provider.hasAccount).isFalse()
    }

    @Test
    fun `a contacts permission revoked while the app was closed is seen at the start`() = runTest {
        provider.hasAccount = true
        provider.rows += CardRow(5, "old", 1, labels.fingerprint)
        provider.canWrite = false
        start()
        assertThat(provider.hasAccount).isFalse()
        assertThat(provider.rows).isEmpty()
    }

    @Test
    fun `a book contact deleted while the app runs leaves the card after one pause, without a restart`() = runTest {
        start()
        provider.book.remove("key-taras")
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE - 1.milliseconds)
        runCurrent()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L, 2L)
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L)
    }

    @Test
    fun `a burst of changes, as a contacts sync makes, runs one pass`() = runTest {
        start()
        val before = told
        repeat(10) {
            phoneBook.change()
            advanceTimeBy(500.milliseconds)
        }
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        // Nothing on the card changed, so the one tell is the pass's own
        assertThat(told - before).isEqualTo(1)
    }

    @Test
    fun `a book contact renamed while the app runs is told to the People Directory`() = runTest {
        start()
        val before = told
        val applied = provider.applied
        provider.names[1] = "Olena K."
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        // The card's rows need nothing (the book's own name shows); the directory serves the name, so the system reads it again
        assertThat(provider.applied).isEqualTo(applied)
        assertThat(told - before).isEqualTo(1)
    }

    @Test
    fun `Spiral's account removed in the phone settings is honoured while the app runs`() = runTest {
        start()
        provider.removedInSettings()
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        assertThat(memory.declined).containsExactly(me)
        assertThat(provider.hasAccount).isFalse()
    }

    @Test
    fun `the book is not observed when phone lookup found nobody`() = runTest {
        store.clear(me)
        start()
        assertThat(phoneBook.observers).isEqualTo(0)
    }

    @Test
    fun `the book is not observed without the contacts permission`() = runTest {
        provider.canWrite = false
        start()
        assertThat(phoneBook.observers).isEqualTo(0)
    }

    @Test
    fun `the book is not observed when nobody is signed in`() = runTest {
        sessions.removeSession(me.value)
        start()
        assertThat(phoneBook.observers).isEqualTo(0)
    }

    @Test
    fun `the book is observed while active, and no longer after a sign-out`() = runTest {
        start()
        assertThat(phoneBook.observers).isEqualTo(1)
        sessions.removeSession(me.value)
        runCurrent()
        assertThat(phoneBook.observers).isEqualTo(0)
    }

    @Test
    fun `phone lookup turned off stops observing the book`() = runTest {
        start()
        store.clear(me)
        runCurrent()
        assertThat(phoneBook.observers).isEqualTo(0)
        // On again: observed again
        store.update(me, store.generation(me)) { listOf(olena) }
        runCurrent()
        assertThat(phoneBook.observers).isEqualTo(1)
    }

    @Test
    fun `the contacts permission lost, the next change removes the card and stops observing`() = runTest {
        start()
        provider.canWrite = false
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        assertThat(provider.hasAccount).isFalse()
        assertThat(phoneBook.observers).isEqualTo(0)
    }

    @Test
    fun `the card's own writes, seen by the observer, end after one more pass`() = runTest {
        provider.onWrite = { phoneBook.change() }
        start()
        provider.book.remove("key-taras")
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        val applied = provider.applied
        val toldNow = told
        repeat(5) {
            advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
            runCurrent()
        }
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L)
        assertThat(provider.applied).isEqualTo(applied)
        // The pass after the card's own write tells once more; the directory skips what it already gave
        assertThat(told - toldNow).isEqualTo(1)
    }

    @Test
    fun `the book is not observed once Spiral's account was removed in the phone settings`() = runTest {
        start()
        provider.removedInSettings()
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        assertThat(phoneBook.observers).isEqualTo(0)
        // A new process: still kept off, still nothing observed
        start()
        assertThat(phoneBook.observers).isEqualTo(0)
    }

    @Test
    fun `with every matched book contact gone, the book is still observed, so a contact restored brings its card back`() = runTest {
        start()
        val olenaBook = provider.book.remove("key-olena")!!
        val tarasBook = provider.book.remove("key-taras")!!
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        assertThat(provider.hasAccount).isFalse()
        assertThat(phoneBook.observers).isEqualTo(1)
        provider.book["key-olena"] = olenaBook
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L)
        assertThat(tarasBook.contactId).isEqualTo(2L)
    }

    @Test
    fun `a book that could not be read after a change keeps the card and tells nothing`() = runTest {
        start()
        val before = told
        provider.failBook = true
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE)
        runCurrent()
        assertThat(provider.hasAccount).isTrue()
        assertThat(provider.rows.map { it.contactId }).containsExactly(1L, 2L)
        assertThat(told).isEqualTo(before)
    }

    @Test
    fun `a book change pending when the matches change is still told by the pass that replaces it`() = runTest {
        start()
        val before = told
        provider.names[1] = "Olena K."
        phoneBook.change()
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE / 2)
        runCurrent()
        // A match whose book contact isn't there: the card's rows stay as they are
        val ghost = ContactMatch("l3", "key-ghost", E164("+380931112233"), UserId("@ghost:spiral.md"))
        store.update(me, store.generation(me)) { it + ghost }
        runCurrent()
        assertThat(told - before).isEqualTo(1)
        advanceTimeBy(ContactCardStartupHook.BOOK_PAUSE * 2)
        runCurrent()
        assertThat(told - before).isEqualTo(1)
    }
}
