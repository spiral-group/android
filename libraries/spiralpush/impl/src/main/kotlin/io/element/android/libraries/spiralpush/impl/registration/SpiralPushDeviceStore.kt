/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.androidutils.hash.hash
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/**
 * What the phone knows of its rows in the platform's push registry, for one session.
 *
 * @property pushKey the session's push key at Spiral's own gateway (a Firebase id), or `null`: none yet, removed, another provider.
 * @property onServer the keys the platform may hold for this session: each is added before its registration is sent, so a request
 *   cut short is still removed later, and leaves only when the platform answered its removal.
 * @property registered the key whose registration the platform last accepted, while it holds it.
 */
data class SpiralPushDeviceRecord(
    val pushKey: String? = null,
    val onServer: Set<String> = emptySet(),
    val registered: String? = null,
)

interface SpiralPushDeviceStore {
    suspend fun state(): SpiralPushDeviceRecord
    suspend fun update(transform: (SpiralPushDeviceRecord) -> SpiralPushDeviceRecord)

    /** The session is gone. */
    suspend fun reset()
}

fun interface SpiralPushDeviceStoreFactory {
    fun getOrCreate(sessionId: SessionId): SpiralPushDeviceStore
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultSpiralPushDeviceStoreFactory(
    private val preferenceDataStoreFactory: PreferenceDataStoreFactory,
) : SpiralPushDeviceStoreFactory {
    // One DataStore per file at a time, so they are kept
    private val stores = ConcurrentHashMap<SessionId, SpiralPushDeviceStore>()

    override fun getOrCreate(sessionId: SessionId): SpiralPushDeviceStore = stores.getOrPut(sessionId) {
        // Hashed: an MXID can be 255 characters and exotic, as UserPushStoreDataStore does
        DataStoreSpiralPushDeviceStore(preferenceDataStoreFactory.create("spiral_push_${sessionId.value.hash().take(16)}"))
    }
}

class DataStoreSpiralPushDeviceStore(
    private val store: DataStore<Preferences>,
) : SpiralPushDeviceStore {
    private val pushKey = stringPreferencesKey("pushKey")
    private val onServer = stringSetPreferencesKey("onServer")
    private val registered = stringPreferencesKey("registered")

    override suspend fun state(): SpiralPushDeviceRecord = store.data.first().toState()

    override suspend fun update(transform: (SpiralPushDeviceRecord) -> SpiralPushDeviceRecord) {
        store.edit { preferences ->
            val next = transform(preferences.toState())
            if (next.pushKey == null) preferences.remove(pushKey) else preferences[pushKey] = next.pushKey
            if (next.onServer.isEmpty()) preferences.remove(onServer) else preferences[onServer] = next.onServer
            if (next.registered == null) preferences.remove(registered) else preferences[registered] = next.registered
        }
    }

    override suspend fun reset() {
        store.edit { it.clear() }
    }

    private fun Preferences.toState() = SpiralPushDeviceRecord(this[pushKey], this[onServer].orEmpty(), this[registered])
}
