/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import timber.log.Timber

/**
 * One word a chat, which only this device keeps, for each account; an account's words go with it. Whoever holds these contributes them to
 * the set of [SessionRemovalCleanup]s: a listener would be made with its owner, and a session can be removed where no call or chat ever was.
 */
internal class ChatWords(
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
    name: String,
    /** What it is, for the log: «picked assistant». */
    private val what: String,
) : SessionRemovalCleanup {
    private val store: DataStore<Preferences> = preferenceDataStoreFactory.create(name)

    /** Null when none is kept. It throws what the device's storage does. */
    fun follow(sessionId: SessionId, roomId: RoomId): Flow<String?> = store.data.map { it[key(sessionId, roomId)] }

    suspend fun read(sessionId: SessionId, roomId: RoomId): Result<String?> = runCatchingExceptions { follow(sessionId, roomId).first() }
        .onFailure { Timber.w("The chat's %s couldn't be read: %s", what, it.javaClass.simpleName) }

    /** Null forgets it. */
    suspend fun keep(sessionId: SessionId, roomId: RoomId, word: String?): Result<Unit> = edit("kept") {
        val key = key(sessionId, roomId)
        if (word == null) it.remove(key) else it[key] = word
    }

    override suspend fun onSessionRemoved(userId: String) {
        edit("forgotten") { words -> words.asMap().keys.filter { it.name.startsWith(SessionId(userId).prefix) }.forEach { words.remove(it) } }
    }

    private suspend fun edit(done: String, block: (MutablePreferences) -> Unit): Result<Unit> = runCatchingExceptions { store.edit { block(it) } }
        .map { }
        .onFailure { Timber.w("A chat's %s couldn't be %s: %s", what, done, it.javaClass.simpleName) }

    private fun key(sessionId: SessionId, roomId: RoomId) = stringPreferencesKey(sessionId.prefix + roomId.value)

    /** No Matrix id holds a space. */
    private val SessionId.prefix: String get() = "$value "
}
