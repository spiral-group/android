/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.presence

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException

interface SpiralPresenceService {
    /**
     * Asks the server for the presence of [userId]. Failures are [ClientException]s; a `MatrixApi` one of kind `Forbidden`
     * means no room is shared with the user for now.
     */
    suspend fun getPresence(userId: UserId): Result<SpiralUserPresence>

    /**
     * Sets the state the next syncs carry, and with [immediate] sends it to the server at once too.
     */
    suspend fun setOwnPresence(state: SpiralPresenceState, immediate: Boolean): Result<Unit>
}
