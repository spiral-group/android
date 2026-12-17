/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl

import dev.zacsweers.metro.Inject
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.delay
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Firebase dropped pushes it kept for this phone (more than 100 waited, A13 § 9.4): every signed-in account syncs once, so what the
 * lost pushes were about reaches the app and its notifications the way a sync brings them. Nothing is shown for the loss itself.
 */
@Inject
class SpiralDeletedMessages(
    private val sessionStore: SessionStore,
    private val matrixClientProvider: MatrixClientProvider,
    private val appForegroundStateService: AppForegroundStateService,
) {
    suspend operator fun invoke() {
        val sessions = runCatchingExceptions { sessionStore.getAllSessions() }.getOrElse {
            Timber.w("Dropped pushes: the accounts could not be read: ${it.javaClass.simpleName}")
            return
        }
        if (sessions.isEmpty()) return
        // Every session's sync runs while this is held (SyncOrchestrator), also by a push's sync; let go whatever happens, or the syncs
        // would never stop
        appForegroundStateService.updateIsSyncingNotificationEvent(true)
        try {
            var restored = 0
            for (session in sessions) {
                // One account that can't be restored doesn't keep the others from syncing
                matrixClientProvider.getOrRestore(SessionId(session.userId))
                    .onSuccess { restored++ }
                    .onFailure { Timber.w("Dropped pushes: an account could not be restored: ${it.javaClass.simpleName}") }
            }
            Timber.i("Dropped pushes: syncing $restored of ${sessions.size} accounts once")
            if (restored > 0) delay(SYNC_TIME)
        } finally {
            appForegroundStateService.updateIsSyncingNotificationEvent(false)
        }
    }

    companion object {
        val SYNC_TIME: Duration = 10.seconds
    }
}
