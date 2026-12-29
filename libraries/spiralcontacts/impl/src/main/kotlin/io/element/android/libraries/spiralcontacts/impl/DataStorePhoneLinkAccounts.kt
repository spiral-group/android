/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralcontacts.api.PhoneLinkAccounts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import timber.log.Timber

/**
 * One nonce in a small file per account, gone with its session. It isn't timed: whose link it was stays true, a page may take 25 minutes from the
 * button to the way back (15 for the link, ten for its code), and a link opened a second time still has to find its account.
 */
@ContributesBinding(AppScope::class)
class DataStorePhoneLinkAccounts(
    private val dataStores: SpiralSessionDataStores,
    private val sessionStore: SessionStore,
) : PhoneLinkAccounts {
    override suspend fun remember(sessionId: SessionId, nonce: String, sessionScope: CoroutineScope) {
        runCatchingExceptions { dataStores.get(sessionId, SpiralSessionFile.PhoneLink, sessionScope).edit { it[NONCE] = nonce } }
            .onFailure { Timber.w("Whose link this is could not be kept: ${it.javaClass.simpleName}") }
    }

    override suspend fun accountOf(nonce: String): SessionId? = sessionStore.getAllSessions()
        .map { SessionId(it.userId) }
        .firstOrNull { nonceOf(it) == nonce }

    /** The file is held only while it is read: held for longer, it would outlive its account's sign-out. */
    private suspend fun nonceOf(sessionId: SessionId): String? = runCatchingExceptions {
        coroutineScope { dataStores.get(sessionId, SpiralSessionFile.PhoneLink, this).data.first()[NONCE] }
    }.onFailure { Timber.w("Whose link this is could not be read: ${it.javaClass.simpleName}") }.getOrNull()

    private companion object {
        val NONCE = stringPreferencesKey("nonce")
    }
}
