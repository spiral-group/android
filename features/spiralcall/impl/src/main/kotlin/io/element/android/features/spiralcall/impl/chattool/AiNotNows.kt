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
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup
import kotlinx.coroutines.flow.first
import timber.log.Timber

/**
 * The «Not now» somebody said to AI over their call translation, which records nothing on the server: one an account, with the version of the
 * text it was said to, on this phone only and gone with the account. When to keep it is Rust's to say
 * ([io.element.android.libraries.agents.api.tools.CallTranslationStep.End.remembersNotNow]).
 */
interface AiNotNows {
    /** The version it was said to; null when it wasn't. A failure when that couldn't be read, which isn't «never». */
    suspend fun read(sessionId: SessionId): Result<String?>

    suspend fun keep(sessionId: SessionId, version: String)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<AiNotNows>())
@ContributesIntoSet(AppScope::class, binding = binding<SessionRemovalCleanup>())
class DataStoreAiNotNows(preferenceDataStoreFactory: PreferenceDataStoreFactory) : AiNotNows, SessionRemovalCleanup {
    private val store: DataStore<Preferences> = preferenceDataStoreFactory.create("spiral_ai_not_nows")

    override suspend fun read(sessionId: SessionId): Result<String?> = runCatchingExceptions { store.data.first()[key(sessionId.value)] }
        .onFailure { Timber.w("The «Not now» to AI couldn't be read: %s", it.javaClass.simpleName) }

    override suspend fun keep(sessionId: SessionId, version: String) = edit { it[key(sessionId.value)] = version }

    override suspend fun onSessionRemoved(userId: String) = edit { it.remove(key(userId)) }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        runCatchingExceptions { store.edit { block(it) } }
            .onFailure { Timber.w("The «Not now» to AI couldn't be stored: %s", it.javaClass.simpleName) }
    }

    private fun key(userId: String) = stringPreferencesKey(userId)
}
