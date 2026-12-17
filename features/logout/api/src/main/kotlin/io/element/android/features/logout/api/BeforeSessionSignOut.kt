/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.logout.api

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.SessionId

/**
 * A [BeforeSignOut] that needs only the session's client, not its graph, so it also runs when every account is signed out at once
 * with no session graph at hand: the app PIN's lockout (A13 § 5.6). Contributed into the app's set; the session's
 * [BeforeSignOutSteps] run these too, beside the session's own, under the same bound.
 */
interface BeforeSessionSignOut {
    suspend fun run(matrixClient: MatrixClient)

    /** The server refused the sign-out and the session stays: undo what [run] holds back. */
    fun onSignOutRefused(sessionId: SessionId) = Unit
}
