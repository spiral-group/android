/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.SpiralMemberHint
import io.element.android.libraries.matrix.api.spiral.SpiralRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRoomEvents
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class FakeSpiralRoom(
    override val events: SpiralRoomEvents = FakeSpiralRoomEvents(),
    override val roomInfoUpdates: Flow<Unit> = emptyFlow(),
    private val createRtcSessionResult: () -> Result<SpiralRtcSession> = { lambdaError() },
    private val memberHintResult: () -> Result<SpiralMemberHint> = { lambdaError() },
    private val membershipOfResult: (UserId) -> Result<RoomMembershipState?> = { lambdaError() },
    private val ringStateResult: (SpiralRtcRing) -> Result<SpiralRingState> = { lambdaError() },
    private val declineCallResult: (EventId) -> Result<Unit> = { lambdaError() },
) : SpiralRoom {
    override suspend fun createRtcSession(): Result<SpiralRtcSession> = simulateLongTask {
        createRtcSessionResult()
    }

    override suspend fun memberHint(): Result<SpiralMemberHint> = simulateLongTask {
        memberHintResult()
    }

    override suspend fun membershipOf(userId: UserId): Result<RoomMembershipState?> = simulateLongTask {
        membershipOfResult(userId)
    }

    override suspend fun ringState(ring: SpiralRtcRing): Result<SpiralRingState> = simulateLongTask {
        ringStateResult(ring)
    }

    override suspend fun declineCall(ringEventId: EventId): Result<Unit> = simulateLongTask {
        declineCallResult(ringEventId)
    }
}
