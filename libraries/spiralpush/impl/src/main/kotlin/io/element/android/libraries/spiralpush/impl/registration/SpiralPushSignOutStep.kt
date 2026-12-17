/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import io.element.android.features.logout.api.BeforeSessionSignOut
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.SessionId

/**
 * Takes the phone off the platform's pushes before any sign-out the person asked for, and the app PIN's lockout, while the token
 * still works: afterwards it is dead and nothing could remove the rows. A refused sign-out registers the phone again, so a session
 * that stays is never left without its pushes.
 */
@ContributesIntoSet(AppScope::class)
class SpiralPushSignOutStep(
    private val spiralPushDevices: SpiralPushDevices,
) : BeforeSessionSignOut {
    override suspend fun run(matrixClient: MatrixClient) = spiralPushDevices.endSession(matrixClient)

    override fun onSignOutRefused(sessionId: SessionId) = spiralPushDevices.sessionStays(sessionId)
}
