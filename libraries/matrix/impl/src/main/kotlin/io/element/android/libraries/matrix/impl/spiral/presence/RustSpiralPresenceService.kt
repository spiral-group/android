/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.presence

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.api.spiral.presence.SpiralUserPresence
import io.element.android.libraries.matrix.impl.exception.mapClientException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.Client

class RustSpiralPresenceService(
    private val client: Client,
    private val dispatcher: CoroutineDispatcher,
) : SpiralPresenceService {
    override suspend fun getPresence(userId: UserId): Result<SpiralUserPresence> = withContext(dispatcher) {
        runCatchingExceptions {
            client.getUserPresence(userId.value).map()
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun setOwnPresence(state: SpiralPresenceState, immediate: Boolean): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions {
            client.setPresence(state.map(), immediate)
        }.mapFailure { it.mapClientException() }
    }
}
