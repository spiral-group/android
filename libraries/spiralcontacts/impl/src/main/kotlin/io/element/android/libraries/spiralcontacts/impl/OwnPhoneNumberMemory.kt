/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

/** The last good answer about the own number, so that the next start of the app draws its screens as they will be. */
interface OwnPhoneNumberMemory {
    /** Null when nothing was kept. */
    suspend fun read(): OwnPhoneNumberState?

    suspend fun write(state: OwnPhoneNumberState)
}

/** Three flags in one small file per account, gone with its session: no digit of the number is kept on the device. */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DataStoreOwnPhoneNumberMemory(
    dataStores: SpiralSessionDataStores,
    matrixClient: MatrixClient,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) : OwnPhoneNumberMemory {
    private val store = dataStores.get(matrixClient.sessionId, SpiralSessionFile.OwnPhoneNumber, sessionCoroutineScope)

    override suspend fun read(): OwnPhoneNumberState? {
        val preferences = store.data.first()
        return when (preferences[AVAILABLE]) {
            null -> null
            false -> OwnPhoneNumberState.Unavailable
            true -> OwnPhoneNumberState.Known(
                hasNumber = preferences[HAS_NUMBER] == true,
                mayLookUp = preferences[MAY_LOOK_UP] == true,
                number = null,
            )
        }
    }

    override suspend fun write(state: OwnPhoneNumberState) {
        if (state is OwnPhoneNumberState.Unknown) return
        val known = state as? OwnPhoneNumberState.Known
        store.edit { preferences ->
            preferences[AVAILABLE] = known != null
            preferences[HAS_NUMBER] = known?.hasNumber == true
            preferences[MAY_LOOK_UP] = known?.mayLookUp == true
        }
    }

    private companion object {
        val AVAILABLE = booleanPreferencesKey("available")
        val HAS_NUMBER = booleanPreferencesKey("has_number")
        val MAY_LOOK_UP = booleanPreferencesKey("may_look_up")
    }
}
