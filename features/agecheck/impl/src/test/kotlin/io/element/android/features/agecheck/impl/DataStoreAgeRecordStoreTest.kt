/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.api.isClosed
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory as SpiralPreferenceDataStoreFactory

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreAgeRecordStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val names = mutableListOf<String>()

    @Test
    fun `nothing is kept at first`() = runTest {
        assertThat(aStore().first.record.first()).isNull()
    }

    @Test
    fun `an adult is a day and a revision, a closed app only its reason, and each takes the other's place`() = runTest {
        val (store, file) = aStore()
        store.keep(SpiralAgeRecord.Adult(checkedOn = 20_802, revision = 1))
        val adult = store.record.first() as SpiralAgeRecord.Adult
        assertThat(adult.checkedOn to adult.revision).isEqualTo(20_802 to 1)
        assertThat(file.keys()).containsExactly("passedOn", "revision")
        assertNothingSaysAge(file)

        for (reason in SpiralAgeClosedReason.entries) {
            store.keep(SpiralAgeRecord.Closed(reason))
            assertThat((store.record.first() as SpiralAgeRecord.Closed).reason).isEqualTo(reason)
            assertThat(file.keys()).containsExactly("closed")
            assertNothingSaysAge(file)
        }

        store.keep(null)
        assertThat(store.record.first()).isNull()
        assertThat(file.keys()).isEmpty()
    }

    @Test
    fun `a closing is seen though the file can't be read, and one decided in this process stands though it can't be written`() = runTest {
        for (file in listOf(BrokenDataStore(canRead = false, canWrite = true), BrokenDataStore(canRead = true, canWrite = false), BrokenDataStore())) {
            val store = DataStoreAgeRecordStore(factory { file })
            val appClosed = DefaultAppClosed(store, backgroundScope)
            assertThat(appClosed.isClosed()).isFalse()

            assertThat(runCatchingExceptions { store.keep(SpiralAgeRecord.Closed(SpiralAgeClosedReason.Refused)) }.isSuccess).isEqualTo(file.canWrite)
            runCurrent()
            assertThat((store.record.first() as SpiralAgeRecord.Closed).reason).isEqualTo(SpiralAgeClosedReason.Refused)
            assertThat(appClosed.isClosed()).isTrue()

            runCatchingExceptions { store.keep(null) }
            runCurrent()
            assertThat(store.record.first()).isNull()
            assertThat(appClosed.isClosed()).isFalse()
        }
    }

    private class BrokenDataStore(val canRead: Boolean = false, val canWrite: Boolean = false) : DataStore<Preferences> {
        private val written = MutableStateFlow(emptyPreferences())
        override val data = if (canRead) written else flow { throw IOException("unreadable") }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            if (!canWrite) throw IOException("full")
            return transform(written.value).also { written.value = it }
        }
    }

    /** A law has the store's answer deleted after the check: neither a value nor a name on the disk may hold it (Texas, § 121.055(b)). */
    private suspend fun assertNothingSaysAge(file: DataStore<Preferences>) {
        val written = file.data.first().asMap().flatMap { (key, value) -> listOf(key.name, "$value") } + names
        for (word in listOf("age", "adult", "minor", "under", "18", "refused")) {
            assertThat(written.filter { it.contains(word, ignoreCase = true) }).isEmpty()
        }
    }

    private suspend fun DataStore<Preferences>.keys() = data.first().asMap().keys.map { it.name }

    private fun TestScope.aStore(): Pair<DataStoreAgeRecordStore, DataStore<Preferences>> {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { folder.root.resolve("age.preferences_pb") }
        return DataStoreAgeRecordStore(factory { name -> dataStore.also { names += name } }) to dataStore
    }

    private fun factory(dataStore: (String) -> DataStore<Preferences>) = object : SpiralPreferenceDataStoreFactory {
        override fun create(name: String) = dataStore(name)
    }
}
