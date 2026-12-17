/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * All that the phone keeps of the age check, one for all its accounts: the day it was passed and under which revision, or which screen a
 * closed app shows. What is written says nothing of age, in its values or its names, since a law has the store's answer deleted after the
 * check (Texas, § 121.055(b)). Not in a backup nor a transfer to another phone, as nothing of the app's is, and not cleared by a sign-out:
 * it is about the person's store account, not about Spiral's.
 */
interface AgeRecordStore {
    val record: Flow<SpiralAgeRecord?>

    suspend fun keep(record: SpiralAgeRecord?)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DataStoreAgeRecordStore(
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
) : AgeRecordStore {
    private val store = preferenceDataStoreFactory.create("spiral_notice")
    private val closedKey = stringPreferencesKey("closed")
    private val passedOnKey = intPreferencesKey("passedOn")
    private val revisionKey = intPreferencesKey("revision")

    // What was decided in this process stands in it, whether or not the file took it
    private val decided = MutableStateFlow<Decided?>(null)

    // A file that can't be read is no record, and the next check asks again: the app must not wait for it for good
    private val written = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it.toRecord() }

    override val record: Flow<SpiralAgeRecord?> = combine(decided, written) { decided, written -> if (decided != null) decided.record else written }

    override suspend fun keep(record: SpiralAgeRecord?) {
        try {
            store.edit { preferences ->
                preferences.clear()
                when (record) {
                    null -> Unit
                    is SpiralAgeRecord.Closed -> preferences[closedKey] = record.reason.written()
                    is SpiralAgeRecord.Adult -> {
                        preferences[passedOnKey] = record.checkedOn
                        preferences[revisionKey] = record.revision
                    }
                }
            }
        } finally {
            // Last: the closing it tells of ends the screen that asked, and the write with it
            decided.value = Decided(record)
        }
    }

    private class Decided(val record: SpiralAgeRecord?)

    private fun Preferences.toRecord(): SpiralAgeRecord? {
        SpiralAgeClosedReason.entries.find { it.written() == this[closedKey] }?.let { return SpiralAgeRecord.Closed(it) }
        return SpiralAgeRecord.Adult(
            checkedOn = this[passedOnKey] ?: return null,
            revision = this[revisionKey] ?: return null,
        )
    }

    /** The closed app's screen. Not the enum's names, which are the rule's and may say more. */
    private fun SpiralAgeClosedReason.written() = when (this) {
        SpiralAgeClosedReason.Refused -> "main"
        SpiralAgeClosedReason.NotShared -> "share"
        SpiralAgeClosedReason.VerificationNeeded -> "verify"
    }
}
