/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.api.spiral.presence.SpiralUserPresence
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask

class FakeSpiralPresenceService(
    private val getPresenceResult: (UserId) -> Result<SpiralUserPresence> = { lambdaError() },
    private val setOwnPresenceResult: (SpiralPresenceState, Boolean) -> Result<Unit> = { _, _ -> lambdaError() },
) : SpiralPresenceService {
    override suspend fun getPresence(userId: UserId): Result<SpiralUserPresence> = simulateLongTask {
        getPresenceResult(userId)
    }

    override suspend fun setOwnPresence(state: SpiralPresenceState, immediate: Boolean): Result<Unit> = simulateLongTask {
        setOwnPresenceResult(state, immediate)
    }
}
