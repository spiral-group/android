/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RingRefusalTest {
    private val ann = UserId("@ann:spiral.md")
    private val devices = listOf(DeviceId("ONE"), DeviceId("TWO"))

    @Test
    fun `an unverified device is set aside for that person alone, and no verification is withdrawn`() = runTest {
        val ignored = mutableListOf<Map<UserId, List<DeviceId>>>()
        val events = FakeSpiralRoomEvents(ignoreDeviceTrustResult = {
            ignored += it
            Result.success(Unit)
        })
        assertThat(refusals(events).setAside(A_SESSION_ID, A_ROOM_ID, RingRefusal(ann, devices)).isSuccess).isTrue()
        assertThat(ignored).containsExactly(mapOf(ann to devices))
    }

    @Test
    fun `a reset identity's verification is withdrawn for that person alone, and no device is set aside`() = runTest {
        val withdrawn = mutableListOf<List<UserId>>()
        val events = FakeSpiralRoomEvents(withdrawVerificationResult = {
            withdrawn += it
            Result.success(Unit)
        })
        assertThat(refusals(events).setAside(A_SESSION_ID, A_ROOM_ID, RingRefusal(ann, insecureDevices = null)).isSuccess).isTrue()
        assertThat(withdrawn).containsExactly(listOf(ann))
    }

    @Test
    fun `a refusal that couldn't be set aside, or whose room isn't known, is a failure`() = runTest {
        val events = FakeSpiralRoomEvents(withdrawVerificationResult = { Result.failure(IllegalStateException("No network")) })
        val refusal = RingRefusal(ann, insecureDevices = null)
        assertThat(refusals(events).setAside(A_SESSION_ID, A_ROOM_ID, refusal).isFailure).isTrue()
        val noRoom = MatrixRingRefusals(FakeMatrixClientProvider { Result.success(FakeMatrixClient()) })
        assertThat(noRoom.setAside(A_SESSION_ID, A_ROOM_ID, refusal).isFailure).isTrue()
    }

    private fun refusals(events: FakeSpiralRoomEvents): MatrixRingRefusals {
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, FakeBaseRoom(spiral = FakeSpiralRoom(events = events))) }
        return MatrixRingRefusals(FakeMatrixClientProvider { Result.success(client) })
    }
}
