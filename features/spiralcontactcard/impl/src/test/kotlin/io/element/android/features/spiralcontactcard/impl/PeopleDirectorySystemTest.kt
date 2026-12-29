/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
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
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PeopleDirectorySystemTest {
    private val activity get() = Robolectric.buildActivity(Activity::class.java).get()

    @Test
    fun `the directory exists from Android 17 QPR2, not before`() {
        assertThat(PeopleContractNames.isSupported(3_700_002)).isTrue()
        assertThat(PeopleContractNames.isSupported(3_800_000)).isTrue()
        assertThat(PeopleContractNames.isSupported(3_700_001)).isFalse()
        assertThat(PeopleContractNames.isSupported(3_700_000)).isFalse()
        assertThat(PeopleContractNames.isSupported(3_600_001)).isFalse()
    }

    @Test
    fun `at the start it is enabled on 37_2 and left disabled below, once per process`() = runTest {
        val enabled = mutableListOf<Boolean>()
        PeopleDirectoryStartupHook({ 3_700_002 }, { enabled += it }).apply {
            onAppStartup(activity)
            onAppStartup(activity)
        }
        PeopleDirectoryStartupHook({ 3_700_001 }, { enabled += it }).onAppStartup(activity)
        assertThat(enabled).containsExactly(true, false).inOrder()
    }

    @Test
    fun `the manifest's provider and activity start disabled, and are enabled only when asked`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val packageManager = context.packageManager
        val provider = ComponentName(context, PeopleDirectoryProvider::class.java)
        val activity = ComponentName(context, PeopleInteractionActivity::class.java)
        assertThat(packageManager.getProviderInfo(provider, PackageManager.MATCH_DISABLED_COMPONENTS).enabled).isFalse()
        assertThat(packageManager.getActivityInfo(activity, PackageManager.MATCH_DISABLED_COMPONENTS).enabled).isFalse()
        AndroidPeopleDirectoryComponents(context).setEnabled(true)
        assertThat(packageManager.getComponentEnabledSetting(provider)).isEqualTo(PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        assertThat(packageManager.getComponentEnabledSetting(activity)).isEqualTo(PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        AndroidPeopleDirectoryComponents(context).setEnabled(false)
        assertThat(packageManager.getComponentEnabledSetting(provider)).isEqualTo(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
    }

    @Test
    fun `only the system may read it or start its interaction`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val packageManager = context.packageManager
        val provider = packageManager.getProviderInfo(ComponentName(context, PeopleDirectoryProvider::class.java), PackageManager.MATCH_DISABLED_COMPONENTS)
        val activity = packageManager.getActivityInfo(ComponentName(context, PeopleInteractionActivity::class.java), PackageManager.MATCH_DISABLED_COMPONENTS)
        assertThat(provider.readPermission).isEqualTo("android.permission.BIND_DIRECTORY_SEARCH")
        assertThat(provider.writePermission).isEqualTo("android.permission.BIND_DIRECTORY_SEARCH")
        assertThat(activity.permission).isEqualTo("android.permission.BIND_DIRECTORY_SEARCH")
    }

    private class FakePeopleProviderClient : PeopleProviderClient {
        val notified = mutableListOf<Pair<Set<String>, Set<String>>>()
        var refreshes = 0
        var fail = false
        var accepts = true
        var acceptsRefresh = true

        override fun notifyChange(phones: Collection<String>, lookupKeys: Collection<String>): Boolean {
            check(!fail) { "no People Provider" }
            notified += phones.toSet() to lookupKeys.toSet()
            return accepts
        }

        override fun requestRefresh(): Boolean {
            refreshes++
            return acceptsRefresh
        }
    }

    private class FakePeopleDirectoryMemory(override var told: Set<String> = emptySet()) : PeopleDirectoryMemory

    private val me = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val olenaMobile = ContactMatch("l1", "key-olena", E164("+380501234567"), olena)
    private val ids = ContactCardIds(ContactCardSecret { ByteArray(32) { 2 } })
    private val olenaKey = ids.of(me, olena, olenaMobile.number)
    private val provider = FakeContactCardProvider(
        book = mutableMapOf("key-olena" to BookContact(contactId = 1, rawContactIds = listOf(11))),
        names = mutableMapOf(1L to "Olena"),
    )
    private val sessions = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true)))
    private val store = FakeContactMatchStore(mapOf(me to listOf(olenaMobile)))

    private fun TestScope.notifier(client: FakePeopleProviderClient, memory: FakePeopleDirectoryMemory, sdk: Int = 3_700_002) = SpiralPeopleDirectoryNotifier(
        { sdk },
        client,
        PeopleDirectorySource(provider, CardPeople(provider, ids), DefaultDirectoryAccounts(sessions), store, testCoroutineDispatchers()),
        memory,
    )

    /** The card as the mirror writes it, telling [notifier] of each change. */
    private suspend fun TestScope.mirror(notifier: SpiralPeopleDirectoryNotifier) =
        ContactCardMirror(
            provider = provider,
            people = CardPeople(provider, ids),
            labels = { CardLabels("a", "v", "m") },
            memory = FakeContactCardMemory(),
            sessionStore = sessions,
            store = store,
            dispatchers = testCoroutineDispatchers(),
            changes = notifier,
        ).mirrorNow()

    @Test
    fun `a person found is announced by their numbers and key`() = runTest {
        val client = FakePeopleProviderClient()
        val memory = FakePeopleDirectoryMemory()
        mirror(notifier(client, memory))
        assertThat(client.notified).containsExactly(setOf("+380501234567") to setOf(olenaKey))
        assertThat(memory.told).containsExactly(olenaKey)
        assertThat(client.refreshes).isEqualTo(0)
    }

    @Test
    fun `a person gone is announced by the key the system knows them by, and everything is refreshed when nobody is left`() = runTest {
        val client = FakePeopleProviderClient()
        val memory = FakePeopleDirectoryMemory()
        mirror(notifier(client, memory))
        store.update(me, store.generation(me)) { emptyList() }
        mirror(notifier(client, memory))
        assertThat(client.notified.last()).isEqualTo(Pair(emptySet<String>(), setOf(olenaKey)))
        assertThat(client.refreshes).isEqualTo(1)
        assertThat(memory.told).isEmpty()
    }

    @Test
    fun `below 37_2 the system is told nothing`() = runTest {
        val client = FakePeopleProviderClient()
        notifier(client, FakePeopleDirectoryMemory(), sdk = 3_700_001).changed()
        assertThat(client.notified).isEmpty()
        assertThat(client.refreshes).isEqualTo(0)
    }

    @Test
    fun `a directory that could not be read, or a refused notice, forgets nobody it told of`() = runTest {
        mirror(notifier(FakePeopleProviderClient(), FakePeopleDirectoryMemory()))
        val client = FakePeopleProviderClient()
        val memory = FakePeopleDirectoryMemory(told = setOf("old"))
        provider.failRows = true
        notifier(client, memory).changed()
        assertThat(client.notified).isEmpty()
        provider.failRows = false
        client.fail = true
        notifier(client, memory).changed()
        assertThat(memory.told).containsExactly("old")
    }

    @Test
    fun `a notice the system turned down is sent again next time`() = runTest {
        val client = FakePeopleProviderClient().apply { accepts = false }
        val memory = FakePeopleDirectoryMemory(told = setOf("old"))
        mirror(notifier(client, memory))
        assertThat(memory.told).containsExactly("old", olenaKey)
        client.accepts = true
        notifier(client, memory).changed()
        assertThat(client.notified.last()).isEqualTo(Pair(setOf("+380501234567"), setOf("old", olenaKey)))
        assertThat(memory.told).containsExactly(olenaKey)
    }

    @Test
    fun `a person listed in a turned-down notice who then leaves is still told of as gone`() = runTest {
        val client = FakePeopleProviderClient().apply { accepts = false }
        val memory = FakePeopleDirectoryMemory()
        mirror(notifier(client, memory))
        client.accepts = true
        store.update(me, store.generation(me)) { emptyList() }
        mirror(notifier(client, memory))
        assertThat(client.notified.last()).isEqualTo(Pair(emptySet<String>(), setOf(olenaKey)))
        assertThat(memory.told).isEmpty()
    }

    @Test
    fun `when nobody is left, a refresh the system turned down keeps the keys to tell of again`() = runTest {
        val client = FakePeopleProviderClient().apply { acceptsRefresh = false }
        val memory = FakePeopleDirectoryMemory()
        mirror(notifier(client, memory))
        store.update(me, store.generation(me)) { emptyList() }
        mirror(notifier(client, memory))
        assertThat(memory.told).containsExactly(olenaKey)
    }

    @Test
    fun `the same people as the last accepted notice are not told again, a renamed one is`() = runTest {
        val client = FakePeopleProviderClient()
        val notifier = notifier(client, FakePeopleDirectoryMemory())
        mirror(notifier)
        // The pass after the card's own write, seen by the book observer: nothing new for the system
        notifier.changed()
        assertThat(client.notified).hasSize(1)
        provider.names[1L] = "Olena K."
        notifier.changed()
        assertThat(client.notified).hasSize(2)
        assertThat(client.notified.last()).isEqualTo(Pair(setOf("+380501234567"), setOf(olenaKey)))
    }

    @Test
    fun `a notice turned down is not taken as told, so the same people are sent again`() = runTest {
        val client = FakePeopleProviderClient().apply { accepts = false }
        val notifier = notifier(client, FakePeopleDirectoryMemory())
        mirror(notifier)
        notifier.changed()
        assertThat(client.notified).hasSize(2)
    }
}
