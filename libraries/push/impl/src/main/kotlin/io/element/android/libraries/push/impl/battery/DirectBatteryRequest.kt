/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.battery

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.api.GetCurrentPushProvider
import io.element.android.libraries.sessionstorage.api.SessionStore
import timber.log.Timber

/**
 * Whether the app may ask Android directly to stop optimising its battery, rather than open the settings list.
 *
 * Android's Doze table calls the direct request unacceptable for a messenger that can use FCM, and acceptable for one that can't, so
 * Spiral asks directly only while a signed-in account gets its pushes through UnifiedPush; on Firebase the banner opens the settings
 * (`play-package.md` § 4.5, § 13 Q4; operator 2026-12-18). A failed read is a no: the settings screen is the safe answer.
 */
interface DirectBatteryRequest {
    suspend fun isAllowed(): Boolean
}

@ContributesBinding(AppScope::class)
class DefaultDirectBatteryRequest(
    private val sessionStore: SessionStore,
    private val getCurrentPushProvider: GetCurrentPushProvider,
) : DirectBatteryRequest {
    override suspend fun isAllowed(): Boolean = runCatchingExceptions {
        sessionStore.getAllSessions().any { session ->
            getCurrentPushProvider.getCurrentPushProvider(SessionId(session.userId)) == UNIFIED_PUSH_PROVIDER_NAME
        }
    }.onFailure { Timber.w(it, "Could not read the push providers; opening the battery settings") }
        .getOrDefault(false)
}

/** `UnifiedPushConfig.NAME`, which this module can't see: the provider module depends on it, not the other way round. */
internal const val UNIFIED_PUSH_PROVIDER_NAME = "UnifiedPush"
