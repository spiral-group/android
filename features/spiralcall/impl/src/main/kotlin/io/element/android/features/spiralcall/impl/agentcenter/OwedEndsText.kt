/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup
import kotlinx.coroutines.flow.first
import timber.log.Timber

/** What Rust keeps of one account's owed removals: one text, opaque to the app. */
interface OwedEndsText {
    /** Null when there is none, or it couldn't be read. */
    suspend fun read(): String?

    /** Puts [text] in place of what is there, or takes it away; whether it is on the disk. */
    suspend fun write(text: String?): Boolean
}

/** Every account's text, gone with its account. Apart from [DefaultAccountsOwedEnds], as the session store makes its clean-ups. */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<SessionRemovalCleanup>())
class DataStoreOwedEnds(preferenceDataStoreFactory: PreferenceDataStoreFactory) : SessionRemovalCleanup {
    private val store: DataStore<Preferences> = preferenceDataStoreFactory.create("spiral_owed_ends")

    fun of(sessionId: SessionId): OwedEndsText = object : OwedEndsText {
        override suspend fun read(): String? = runCatchingExceptions { store.data.first()[stringPreferencesKey(sessionId.value)] }
            .onFailure { Timber.w("The owed removals couldn't be read: %s", it.javaClass.simpleName) }
            .getOrNull()

        override suspend fun write(text: String?): Boolean = put(sessionId.value, text)
    }

    override suspend fun onSessionRemoved(userId: String) {
        put(userId, text = null)
    }

    private suspend fun put(userId: String, text: String?): Boolean = runCatchingExceptions {
        store.edit { texts ->
            val key = stringPreferencesKey(userId)
            if (text == null) texts.remove(key) else texts[key] = text
        }
    }
        .onFailure { Timber.w("The owed removals couldn't be stored: %s", it.javaClass.simpleName) }
        .isSuccess
}
