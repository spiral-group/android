/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import timber.log.Timber

/** The language the person picked for their calls. */
data class PickedLanguage(
    /** A catalog code; null is «as on the phone». */
    val language: String?,
    /** They picked it, «as on the phone» included. */
    val isPicked: Boolean,
)

/** The person's own language as the device keeps it (W8 § 3.2, iOS `NativeCallMyLanguageStore`): one for the app, like the catalog. */
interface MyLanguageStore {
    suspend fun read(): PickedLanguage

    suspend fun keep(picked: PickedLanguage)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DataStoreMyLanguageStore(preferenceDataStoreFactory: PreferenceDataStoreFactory) : MyLanguageStore {
    private val store: DataStore<Preferences> = preferenceDataStoreFactory.create("spiral_my_language")

    override suspend fun read(): PickedLanguage = runCatchingExceptions { store.data.first() }
        .onFailure { Timber.w("The person's call language couldn't be read: %s", it.javaClass.simpleName) }
        .getOrNull()
        .let { PickedLanguage(it?.get(LANGUAGE), isPicked = it?.get(IS_PICKED) == true) }

    override suspend fun keep(picked: PickedLanguage) {
        runCatchingExceptions {
            store.edit {
                if (picked.language == null) it.remove(LANGUAGE) else it[LANGUAGE] = picked.language
                it[IS_PICKED] = picked.isPicked
            }
        }.onFailure { Timber.w("The person's call language couldn't be kept: %s", it.javaClass.simpleName) }
    }

    private companion object {
        val LANGUAGE = stringPreferencesKey("language")
        val IS_PICKED = booleanPreferencesKey("isPicked")
    }
}
