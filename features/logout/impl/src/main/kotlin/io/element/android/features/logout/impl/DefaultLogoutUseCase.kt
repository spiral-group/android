/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.logout.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.logout.api.BeforeSessionSignOut
import io.element.android.features.logout.api.LogoutUseCase
import io.element.android.features.logout.impl.spiral.runBeforeSignOut
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import timber.log.Timber

@ContributesBinding(AppScope::class)
class DefaultLogoutUseCase(
    private val sessionStore: SessionStore,
    private val matrixClientProvider: MatrixClientProvider,
    // AGENT-PLATFORM: the app PIN's lockout signs every account out: the steps that need no session graph run first (A13 § 5.6)
    private val sessionSteps: Set<BeforeSessionSignOut>,
) : LogoutUseCase {
    override suspend fun logoutAll(ignoreSdkError: Boolean) {
        sessionStore.getAllSessions()
            .map { sessionData ->
                SessionId(sessionData.userId)
            }
            .forEach { sessionId ->
                Timber.d("Logging out sessionId: $sessionId")
                matrixClientProvider.getOrRestore(sessionId).fold(
                    onSuccess = { client ->
                        // AGENT-PLATFORM: while the session can still reach its servers, told when the server refuses (A13 § 5.6)
                        try {
                            runBeforeSignOut(sessionSteps.map { step -> suspend { step.run(client) } })
                            client.logout(userInitiated = true, ignoreSdkError = ignoreSdkError)
                        } catch (failure: Exception) {
                            // A cancellation too, as in `around`: the session stays, so its steps must not stay held back
                            sessionSteps.forEach { step -> runCatchingExceptions { step.onSignOutRefused(sessionId) } }
                            throw failure
                        }
                    },
                    onFailure = { error ->
                        Timber.e(error, "Failed to get or restore MatrixClient for sessionId: $sessionId")
                    }
                )
            }
    }
}
