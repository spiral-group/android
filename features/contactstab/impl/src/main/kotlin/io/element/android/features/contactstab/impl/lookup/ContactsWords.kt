/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.lookup

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Whether this account has been told what is sent of the phone's contacts («Only codes…») and went on. The system's permission is the
 * phone's, for every account on it, so it can't stand for that: no round of an account runs before.
 */
interface ContactsWords {
    val wereAccepted: Flow<Boolean>

    suspend fun accept()
}

/** One flag in a small file of the account, gone with its session. */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DataStoreContactsWords(
    dataStores: SpiralSessionDataStores,
    matrixClient: MatrixClient,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) : ContactsWords {
    private val store = dataStores.get(matrixClient.sessionId, SpiralSessionFile.ContactsWords, sessionCoroutineScope)

    override val wereAccepted: Flow<Boolean> = store.data.map { it[ACCEPTED] == true }

    override suspend fun accept() {
        store.edit { it[ACCEPTED] = true }
    }

    private companion object {
        val ACCEPTED = booleanPreferencesKey("accepted")
    }
}
