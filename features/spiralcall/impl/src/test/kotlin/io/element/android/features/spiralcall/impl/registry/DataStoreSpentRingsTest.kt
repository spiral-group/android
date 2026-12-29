/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.UUID
import androidx.datastore.preferences.core.PreferenceDataStoreFactory as AndroidPreferenceDataStoreFactory

class DataStoreSpentRingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val me = SessionId("@me:spiral.test")
    private val other = SessionId("@other:spiral.test")
    private val clock = FakeSystemClock(1_700_000_000_000)
    private val signedIn = InMemorySessionStore(listOf(aSessionData(me.value), aSessionData(other.value)))

    @Test
    fun `the first use in a process drops the accounts signed out meanwhile and the expired lines`() = runTest {
        val file = File(folder.root, "spent.preferences_pb")
        val firstScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val first = DataStoreSpentRings(factory { AndroidPreferenceDataStoreFactory.create(scope = firstScope) { file } }, clock, signedIn)
        first.spend(me, listOf(EventId("\$old")))
        first.spend(other, listOf(EventId("\$theirs")))
        clock.epochMillisResult += SPENT_RING_LIFETIME_MS / 2
        first.spend(me, listOf(EventId("\$new")))
        firstScope.cancel()

        // [other] signed out in a process without the registry; the first line of [me] is past its day
        clock.epochMillisResult += SPENT_RING_LIFETIME_MS / 2
        val nextScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val raw = AndroidPreferenceDataStoreFactory.create(scope = nextScope) { file }
        val next = DataStoreSpentRings(factory { raw }, clock, InMemorySessionStore(listOf(aSessionData(me.value))))
        assertThat(next.isSpent(me, EventId("\$new"))).isTrue()
        val left = raw.data.first().asMap().mapKeys { it.key.name }
        assertThat(left.keys).containsExactly("spent:${me.value}")
        assertThat(left.getValue("spent:${me.value}") as String).doesNotContain("\$old")
        assertThat(raw.data.first()[stringPreferencesKey("spent:${other.value}")]).isNull()
        nextScope.cancel()
    }

    @Test
    fun `accounts that can't be read are no sign-out`() = runTest {
        val unreadable = object : SessionStore by InMemorySessionStore() {
            override suspend fun getAllSessions(): List<SessionData> = throw IOException("unreadable")
        }
        val file = File(folder.root, "shared.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val store = AndroidPreferenceDataStoreFactory.create(scope = scope) { file }
        DataStoreSpentRings(factory { store }, clock, signedIn).spend(me, listOf(EventId("\$ring")))
        assertThat(DataStoreSpentRings(factory { store }, clock, unreadable).isSpent(me, EventId("\$ring"))).isTrue()
        scope.cancel()
    }

    @Test
    fun `a spent ring is kept for a day after it was spent`() = runTest {
        val rings = DataStoreSpentRings(factory(), clock, signedIn)
        rings.spend(me, listOf(EventId("\$ring")))
        clock.epochMillisResult += 24 * 3_600_000L - 1
        assertThat(rings.isSpent(me, EventId("\$ring"))).isTrue()
        clock.epochMillisResult += 1
        assertThat(rings.isSpent(me, EventId("\$ring"))).isFalse()
    }

    @Test
    fun `spent rings outlive the process`() = runTest {
        val file = File(folder.root, "spent.preferences_pb")
        val firstScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        DataStoreSpentRings(factory { AndroidPreferenceDataStoreFactory.create(scope = firstScope) { file } }, clock, signedIn)
            .spend(me, listOf(EventId("\$ring")))
        firstScope.cancel()

        val nextScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val next = DataStoreSpentRings(factory { AndroidPreferenceDataStoreFactory.create(scope = nextScope) { file } }, clock, signedIn)
        assertThat(next.isSpent(me, EventId("\$ring"))).isTrue()
        nextScope.cancel()
    }

    @Test
    fun `each account has its own, and a sign-out forgets only its own`() = runTest {
        val rings = DataStoreSpentRings(factory(), clock, signedIn)
        rings.spend(me, listOf(EventId("\$mine")))
        rings.spend(other, listOf(EventId("\$theirs")))
        assertThat(rings.isSpent(other, EventId("\$mine"))).isFalse()
        rings.forget(me)
        assertThat(rings.isSpent(me, EventId("\$mine"))).isFalse()
        assertThat(rings.isSpent(other, EventId("\$theirs"))).isTrue()
    }

    @Test
    fun `an account keeps its newest 16`() = runTest {
        val rings = DataStoreSpentRings(factory(), clock, signedIn)
        (1..MAX_KEPT_SPENT_RINGS).forEach { rings.spend(me, listOf(EventId("\$ring$it"))) }
        assertThat(rings.isSpent(me, EventId("\$ring1"))).isTrue()
        rings.spend(me, listOf(EventId("\$ring17")))
        assertThat(rings.isSpent(me, EventId("\$ring1"))).isFalse()
        assertThat(rings.isSpent(me, EventId("\$ring2"))).isTrue()
        assertThat(rings.isSpent(me, EventId("\$ring17"))).isTrue()
    }

    @Test
    fun `a ring spent again lives from its last spend`() = runTest {
        val rings = DataStoreSpentRings(factory(), clock, signedIn)
        rings.spend(me, listOf(EventId("\$ring")))
        clock.epochMillisResult += SPENT_RING_LIFETIME_MS - 1
        rings.spend(me, listOf(EventId("\$ring")))
        clock.epochMillisResult += SPENT_RING_LIFETIME_MS - 1
        assertThat(rings.isSpent(me, EventId("\$ring"))).isTrue()
    }

    private fun factory(create: () -> DataStore<Preferences> = { newStore() }) = object : PreferenceDataStoreFactory {
        override fun create(name: String) = create()
    }

    private fun newStore(): DataStore<Preferences> =
        AndroidPreferenceDataStoreFactory.create { File(folder.root, "${UUID.randomUUID()}.preferences_pb") }
}
