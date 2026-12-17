/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** What this device knows of the account's welcome (iOS `AccountSettings`): [Flags.hasShown] before the write, [Flags.hasSettled] after. */
interface InviteWelcomeStore {
    data class Flags(val hasShown: Boolean, val hasSettled: Boolean)

    suspend fun flags(): Flags

    suspend fun setShown()

    suspend fun setSettled()
}

private val shownKey = booleanPreferencesKey("shown")
private val settledKey = booleanPreferencesKey("settled")

/**
 * `session_<hash>_spiral-invite-welcome`, the process's one store over it ([SpiralSessionDataStores]: a second session graph over the
 * account gets the same one), deleted with the session.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DataStoreInviteWelcomeStore(
    dataStores: SpiralSessionDataStores,
    matrixClient: MatrixClient,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) : InviteWelcomeStore {
    private val store = dataStores.get(matrixClient.sessionId, SpiralSessionFile.InviteWelcome, sessionCoroutineScope)

    override suspend fun flags(): InviteWelcomeStore.Flags =
        store.data.map { InviteWelcomeStore.Flags(hasShown = it[shownKey] == true, hasSettled = it[settledKey] == true) }.first()

    override suspend fun setShown() {
        store.edit { it[shownKey] = true }
    }

    override suspend fun setSettled() {
        store.edit { it[settledKey] = true }
    }
}
