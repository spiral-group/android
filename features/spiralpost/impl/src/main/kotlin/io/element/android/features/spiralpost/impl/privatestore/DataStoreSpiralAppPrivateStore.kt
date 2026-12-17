/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.privatestore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralAppPrivateStore
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

/**
 * [SpiralAppPrivateStore] in the account's `session_<hash>_spiral-post-private` ([store], the process's one DataStore over it, which goes
 * with the session and reads nothing once it has: `SpiralSessionDataStores`). Per post a state key and a write counter: a counter, not a
 * clock, so two writes in one millisecond still have an order, carried on across launches. DataStore keeps the file in memory once read.
 */
class DataStoreSpiralAppPrivateStore(
    private val store: DataStore<Preferences>,
) : SpiralAppPrivateStore {
    override suspend fun read(postEventId: EventId): Result<String> = runCatchingExceptions {
        store.data.first()[stateKey(postEventId)] ?: "{}"
    }

    override suspend fun replace(postEventId: EventId, stateJson: String): Result<Unit> = runCatchingExceptions {
        store.edit { prefs ->
            val written = prefs.asMap().filterKeys { it.name.startsWith(AT) }.mapValues { it.value as Long }
            prefs[stateKey(postEventId)] = stateJson
            prefs[atKey(postEventId.value)] = (written.values.maxOrNull() ?: 0L) + 1
            val posts = written.keys.map { it.name.removePrefix(AT) }.toSet() + postEventId.value
            if (posts.size > SpiralAppPrivateStore.MAX_POSTS) {
                // The least recently written go first
                // Only a new post goes past the bound, so the one written now is never among them
                written.entries.sortedBy { it.value }.take(posts.size - SpiralAppPrivateStore.MAX_POSTS).forEach { (key, _) ->
                    val post = key.name.removePrefix(AT)
                    prefs.remove(stringPreferencesKey(STATE + post))
                    prefs.remove(atKey(post))
                }
            }
        }
    }

    private companion object {
        const val STATE = "state:"
        const val AT = "at:"

        fun stateKey(postEventId: EventId) = stringPreferencesKey(STATE + postEventId.value)

        fun atKey(post: String) = longPreferencesKey(AT + post)
    }
}

@BindingContainer
@ContributesTo(SessionScope::class)
object SpiralAppPrivateStoreBindingContainer {
    /** `session_<hash>_spiral-post-private`, the process's one store over it, deleted with the session. */
    @Provides
    @SingleIn(SessionScope::class)
    fun providesSpiralAppPrivateStore(
        dataStores: SpiralSessionDataStores,
        matrixClient: MatrixClient,
        @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
    ): SpiralAppPrivateStore = DataStoreSpiralAppPrivateStore(
        store = dataStores.get(matrixClient.sessionId, SpiralSessionFile.PostPrivate, sessionCoroutineScope),
    )
}
