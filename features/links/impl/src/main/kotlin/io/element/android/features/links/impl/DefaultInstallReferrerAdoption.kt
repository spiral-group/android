/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.impl

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.SingleIn
import io.element.android.features.links.api.InstallReferrerAdoption
import io.element.android.features.links.api.InstallReferrerSource
import io.element.android.features.links.api.PendingInviteStore
import io.element.android.features.links.api.ReferrerResult
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spirallinks.InstallReferrerInvite
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

private val referrerReadKey = booleanPreferencesKey("referrerRead")
private val splashHeldKey = booleanPreferencesKey("splashHeld")

/**
 * W2, § 11. Google keeps the referrer for 90 days and asks for one call, on the first launch after the install: the flag is set on every
 * answer but a passing failure, and with a session nothing is read at all. The invitation goes through [PendingInviteStore], whose rules
 * decide as for a link: an invitation opened first wins, and another is never put in its place without asking. The flag is written only
 * after the invitation is opened, so a process killed in between asks Play again, and the same token then finds itself stored and opens
 * nothing more. Nothing here logs the referrer: it holds the token.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultInstallReferrerAdoption(
    private val sources: Set<InstallReferrerSource>,
    private val pendingInviteStore: PendingInviteStore,
    private val sessionStore: SessionStore,
    private val systemClock: SystemClock,
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
) : InstallReferrerAdoption {
    private val store = preferenceDataStoreFactory.create("spiral_install_referrer")
    private val mutex = Mutex()

    override suspend fun adopt() = mutex.withLock {
        if (store.data.first()[referrerReadKey] == true) return@withLock
        val source = sources.firstOrNull()
        if (source == null || sessionStore.getAllSessions().isNotEmpty()) {
            markRead()
            return@withLock
        }
        when (val result = withTimeoutOrNull(ANSWER_TIMEOUT) { source.read() } ?: ReferrerResult.TransientFailure) {
            is ReferrerResult.Play -> {
                val token = InstallReferrerInvite.adopt(
                    referrer = result.referrer,
                    clickSeconds = result.clickSeconds,
                    nowSeconds = systemClock.epochMillis() / 1000,
                    hasSession = sessionStore.getAllSessions().isNotEmpty(),
                    stored = pendingInviteStore.pending.first(),
                )
                token?.let { pendingInviteStore.open(it) }
                markRead()
                Timber.i("The install referrer was read, ${if (token == null) "no invitation" else "an invitation"} in it")
            }
            ReferrerResult.NotSupported -> markRead()
            ReferrerResult.TransientFailure -> Timber.i("The install referrer couldn't be read, the next launch asks again")
        }
    }

    // Not under the mutex: adopt() holds it while Play is asked, and the start screen asks this
    override suspend fun claimFirstLaunchHold(): Boolean {
        var isFirst = false
        store.edit { preferences ->
            isFirst = preferences[splashHeldKey] != true
            preferences[splashHeldKey] = true
        }
        return isFirst
    }

    private suspend fun markRead() {
        store.edit { it[referrerReadKey] = true }
    }

    companion object {
        val ANSWER_TIMEOUT = 10.seconds
    }
}

/** The F-Droid build has no source. */
@BindingContainer
@ContributesTo(AppScope::class)
interface InstallReferrerBindings {
    @Multibinds(allowEmpty = true)
    fun installReferrerSources(): Set<InstallReferrerSource>
}
