/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import java.io.File

/**
 * One preferences file on disk, opened as the app opens it. [restart] closes the open store and opens the same file again: what a
 * relaunch of the app keeps, and nothing held in memory.
 */
class PreferencesFile(directory: File) {
    private val file = File(directory, "spiral_catalog.preferences_pb")
    private var job = SupervisorJob()

    var dataStore: DataStore<Preferences> = open()
        private set

    suspend fun restart(): DataStore<Preferences> {
        job.cancelAndJoin()
        job = SupervisorJob()
        dataStore = open()
        return dataStore
    }

    suspend fun close() = job.cancelAndJoin()

    private fun open() = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job), produceFile = { file })
}
