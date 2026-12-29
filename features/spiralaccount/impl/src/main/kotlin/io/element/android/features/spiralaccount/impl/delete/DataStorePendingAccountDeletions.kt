/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralaccount.api.PendingAccountDeletions
import io.element.android.libraries.androidutils.hash.hash
import io.element.android.libraries.androidutils.preferences.DefaultPreferencesCorruptionHandlerFactory
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import java.util.UUID

/** One small app-wide file; it holds hashes of the accounts, not their ids. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DataStorePendingAccountDeletions(
    @ApplicationContext context: Context,
    @AppCoroutineScope appCoroutineScope: CoroutineScope,
) : PendingAccountDeletions {
    // A corrupt file reads as empty, as Element's own stores do: a lost mark shows the plain signed-out page, never a crash at every start
    private val store = PreferenceDataStoreFactory.create(
        corruptionHandler = DefaultPreferencesCorruptionHandlerFactory.replaceWithEmpty(),
        scope = appCoroutineScope,
        migrations = emptyList(),
    ) {
        context.preferencesDataStoreFile("spiral_pending_account_deletions")
    }

    // One entry per account: "<hash of the account>=<mark>"
    override suspend fun pendingMark(userId: String): String? {
        val prefix = userId.hash() + "="
        return store.data.first()[PENDING].orEmpty().firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)
    }

    override suspend fun mark(userId: String): String {
        val mark = UUID.randomUUID().toString()
        val prefix = userId.hash() + "="
        store.edit { it[PENDING] = it[PENDING].orEmpty().filterNot { entry -> entry.startsWith(prefix) }.toSet() + (prefix + mark) }
        return mark
    }

    override suspend fun clear(userId: String) {
        val prefix = userId.hash() + "="
        store.edit { it[PENDING] = it[PENDING].orEmpty().filterNot { entry -> entry.startsWith(prefix) }.toSet() }
    }

    override suspend fun clearMark(userId: String, mark: String) {
        store.edit { it[PENDING] = it[PENDING].orEmpty() - (userId.hash() + "=" + mark) }
    }

    private companion object {
        val PENDING = stringSetPreferencesKey("pending")
    }
}
