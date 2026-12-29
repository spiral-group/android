/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agents.api.OwnAgents
import io.element.android.libraries.agents.api.OwnAgentsOfAccounts
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import kotlinx.coroutines.flow.first
import timber.log.Timber

/** One small file per account, which goes with its session. */
@ContributesBinding(AppScope::class)
class DataStoreOwnAgentsOfAccounts(private val dataStores: SpiralSessionDataStores) : OwnAgentsOfAccounts {
    override fun of(matrixClient: MatrixClient): OwnAgents =
        DataStoreOwnAgents(dataStores.get(matrixClient.sessionId, SpiralSessionFile.OwnAgents, matrixClient.sessionCoroutineScope))
}

private class DataStoreOwnAgents(private val store: DataStore<Preferences>) : OwnAgents {
    override suspend fun known(): List<String>? = runCatchingExceptions { store.data.first()[USER_IDS] }
        .onFailure { Timber.w("My own agents couldn't be read from this phone: %s", it.javaClass.simpleName) }
        .getOrNull()
        ?.sorted()

    override suspend fun keep(userIds: List<String>) {
        runCatchingExceptions { store.edit { it[USER_IDS] = userIds.toSet() } }
            .onFailure { Timber.w("My own agents couldn't be kept on this phone: %s", it.javaClass.simpleName) }
    }

    private companion object {
        val USER_IDS = stringSetPreferencesKey("user_ids")
    }
}
