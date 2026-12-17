/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first

/** Whether this install has seen the catalogue's introduction (I7 § 1.2; iOS `hasSeenInteractivePostIntroduction`). */
interface SpiralCatalogIntroduction {
    suspend fun isSeen(): Boolean

    suspend fun markSeen()
}

/** The flag in [dataStore], per app install. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DataStoreSpiralCatalogIntroduction(
    private val dataStore: DataStore<Preferences>,
) : SpiralCatalogIntroduction {
    @Inject
    constructor(factory: PreferenceDataStoreFactory) : this(factory.create(STORE))

    override suspend fun isSeen(): Boolean = dataStore.data.first()[SEEN] == true

    override suspend fun markSeen() {
        dataStore.edit { it[SEEN] = true }
    }

    private companion object {
        const val STORE = "spiral_catalog_introduction"
        val SEEN = booleanPreferencesKey("seen")
    }
}
