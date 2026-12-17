/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import dev.zacsweers.metro.Inject
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import timber.log.Timber

/**
 * Starts restoring the latest session as the activity is created, instead of after the first frame and the root's read of the
 * navigation state (cold-start-research.md § 5 row 5). Only a session the root would restore itself: the latest, with a valid token.
 * The session cache serialises restores, so the root's own call gets this one's client, or waits for it; a failure here is only logged,
 * and the root's call then restores again on its own path, which decides what a failure means.
 */
@Inject
class SpiralSessionPrewarm(
    private val sessionStore: SessionStore,
    private val matrixClientProvider: MatrixClientProvider,
) {
    suspend fun prewarm() {
        val session = runCatchingExceptions { sessionStore.getLatestSession() }
            .onFailure { Timber.w(it, "The sessions couldn't be read for the early restore") }
            .getOrNull()
            ?.takeIf { it.isTokenValid }
            ?: return
        // The cache can throw outside its result as well (a database it can't open): only logged either way
        runCatchingExceptions { matrixClientProvider.getOrRestore(SessionId(session.userId)).getOrThrow() }
            .onFailure { Timber.w(it, "The early session restore failed; the root restores it again") }
    }
}
