/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral

import io.element.android.libraries.matrix.api.spiral.SpiralMemberHint
import io.element.android.libraries.matrix.api.spiral.SpiralRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRoomEvents
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask

class FakeSpiralRoom(
    override val events: SpiralRoomEvents = FakeSpiralRoomEvents(),
    private val createRtcSessionResult: () -> Result<SpiralRtcSession> = { lambdaError() },
    private val memberHintResult: () -> Result<SpiralMemberHint> = { lambdaError() },
) : SpiralRoom {
    override suspend fun createRtcSession(): Result<SpiralRtcSession> = simulateLongTask {
        createRtcSessionResult()
    }

    override suspend fun memberHint(): Result<SpiralMemberHint> = simulateLongTask {
        memberHintResult()
    }
}
