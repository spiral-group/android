/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralRoom
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.api.spiral.rtc.hasOtherDeviceOf
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRtcSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A ring's room as its watcher reads it (ANDROID-PLAN K3: «mine» is this device): who of this account is in the call, by device. */
class MatrixCallRoomTest {
    @Test
    fun `not in the call, nothing is read and no other device of mine is in it`() = runTest {
        // A session made here would fail the test: none is
        val room = roomWith(participants = listOf(A_USER_ID_2), spiral = FakeSpiralRoom())
        assertThat(MatrixCallRoom(room, A_DEVICE_ID).calls.first()).isEqualTo(RoomCall(hasCall = true, isOtherDeviceOfMineIn = false))
    }

    @Test
    fun `memberships that can't be read decide nothing`() = runTest {
        val room = roomWith(memberships = { Result.failure(IllegalStateException("unknown member")) })
        assertThat(MatrixCallRoom(room, A_DEVICE_ID).calls.first().isOtherDeviceOfMineIn).isNull()
    }

    @Test
    fun `only this device's own membership is no other device of mine`() = runTest {
        val room = roomWith(memberships = { Result.success(listOf(mine(A_DEVICE_ID), peer())) })
        assertThat(MatrixCallRoom(room, A_DEVICE_ID).calls.first().isOtherDeviceOfMineIn).isFalse()
    }

    @Test
    fun `another device of mine in the call is, and the read session is given back with the room`() = runTest {
        val rtc = FakeSpiralRtcSession(membershipsResult = { Result.success(listOf(mine(A_DEVICE_ID), mine(TABLET))) })
        val room = roomWith(spiral = FakeSpiralRoom(createRtcSessionResult = { Result.success(rtc) }))
        val watched = MatrixCallRoom(room, A_DEVICE_ID)
        assertThat(watched.calls.first().isOtherDeviceOfMineIn).isTrue()
        watched.close()
        assertThat(rtc.isClosed).isTrue()
        room.assertDestroyed()
    }

    // Hardening (K3c review): the read session and the close are under one monitor; a session made while the room closed is
    // given back at once (a make cancelled by a newer room state is `RustSpiralRoom.createRtcSession`'s own to give back)
    @Test
    fun `a read session made while the room closed is given back at once`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val made = mutableListOf<FakeSpiralRtcSession>()
        val spiral = object : SpiralRoom by FakeSpiralRoom() {
            override suspend fun createRtcSession(): Result<SpiralRtcSession> {
                gate.await()
                return Result.success(FakeSpiralRtcSession(membershipsResult = { Result.success(emptyList()) }).also(made::add))
            }
        }
        val watched = MatrixCallRoom(roomWith(spiral = spiral), A_DEVICE_ID)
        val reading = backgroundScope.async { watched.calls.first() }
        runCurrent()
        watched.close()
        gate.complete(Unit)
        assertThat(reading.await().isOtherDeviceOfMineIn).isNull()
        assertThat(made.single().isClosed).isTrue()
    }

    @Test
    fun `a room whose call is over has no call, read or not`() = runTest {
        val room = FakeBaseRoom(initialRoomInfo = aRoomInfo(hasRoomCall = false, activeRoomCallParticipants = emptyList()), spiral = FakeSpiralRoom())
        assertThat(MatrixCallRoom(room, A_DEVICE_ID).calls.first()).isEqualTo(RoomCall(hasCall = false, isOtherDeviceOfMineIn = false))
    }

    @Test
    fun `another device of a user is one with the same user and another device id`() {
        val memberships = listOf(mine(A_DEVICE_ID), peer())
        assertThat(memberships.hasOtherDeviceOf(A_SESSION_ID, A_DEVICE_ID)).isFalse()
        assertThat((memberships + mine(TABLET)).hasOtherDeviceOf(A_SESSION_ID, A_DEVICE_ID)).isTrue()
        // The peer's devices are nobody's of mine
        assertThat(listOf(peer()).hasOtherDeviceOf(A_SESSION_ID, A_DEVICE_ID)).isFalse()
        assertThat(emptyList<SpiralRtcMembership>().hasOtherDeviceOf(A_SESSION_ID, A_DEVICE_ID)).isFalse()
    }

    private fun roomWith(
        participants: List<UserId> = listOf(A_SESSION_ID, A_USER_ID_2),
        memberships: () -> Result<List<SpiralRtcMembership>> = { Result.success(emptyList()) },
        spiral: SpiralRoom = FakeSpiralRoom(createRtcSessionResult = { Result.success(FakeSpiralRtcSession(membershipsResult = memberships)) }),
    ) = FakeBaseRoom(initialRoomInfo = aRoomInfo(hasRoomCall = true, activeRoomCallParticipants = participants), spiral = spiral)

    private fun mine(device: DeviceId) = SpiralRtcMembership(A_SESSION_ID, device, "${A_SESSION_ID.value}:${device.value}", null)

    private fun peer() = SpiralRtcMembership(A_USER_ID_2, DeviceId("PEER"), "${A_USER_ID_2.value}:PEER", null)

    private companion object {
        val TABLET = DeviceId("TABLET")
    }
}
