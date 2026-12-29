/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import timber.log.Timber

/** The ring's decline, sent directly (the SDK's `spiral_decline_call`), and what its log says: the kind, never who. */
class MatrixCallRoomsDeclineTest {
    private val logs = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            logs += message + t?.let { " / $it" }.orEmpty()
        }
    }

    @Before
    fun plant() = Timber.plant(tree)

    @After
    fun uproot() = Timber.uproot(tree)

    private fun roomsDeclining(result: Result<Unit>, declined: MutableList<EventId> = mutableListOf()): MatrixCallRooms {
        val room = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                declineCallResult = {
                    declined += it
                    result
                },
            ),
        )
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }
        return MatrixCallRooms(FakeMatrixClientProvider { Result.success(client) }, InMemorySessionStore())
    }

    @Test
    fun `the decline goes out directly`() = runTest {
        val declined = mutableListOf<EventId>()
        assertThat(roomsDeclining(Result.success(Unit), declined).decline(A_SESSION_ID, A_ROOM_ID, RING)).isEqualTo(DeclineSend.SENT)
        assertThat(declined).containsExactly(RING)
    }

    @Test
    fun `only a transient failure is worth another try, every other gives up`() = runTest {
        suspend fun sendOf(failure: Exception) = roomsDeclining(Result.failure(failure)).decline(A_SESSION_ID, A_ROOM_ID, RING)
        assertThat(sendOf(SpiralDirectSendException.Transient())).isEqualTo(DeclineSend.TRANSIENT)
        assertThat(sendOf(SpiralDirectSendException.Failed())).isEqualTo(DeclineSend.REFUSED)
        assertThat(sendOf(SpiralDirectSendException.CrossVerificationRequired())).isEqualTo(DeclineSend.REFUSED)
        assertThat(sendOf(SpiralDirectSendException.IdentityViolations(listOf(BOB)))).isEqualTo(DeclineSend.REFUSED)
        assertThat(sendOf(SpiralDirectSendException.InsecureDevices(mapOf(BOB to listOf(BOBPAD))))).isEqualTo(DeclineSend.REFUSED)
        assertThat(sendOf(IllegalStateException("@bob:server.org"))).isEqualTo(DeclineSend.REFUSED)
    }

    @Test
    fun `an account still restoring is tried again, a room it doesn't have is not`() = runTest {
        val restoring = MatrixCallRooms(FakeMatrixClientProvider { Result.failure(IllegalStateException("no network")) }, InMemorySessionStore())
        assertThat(restoring.decline(A_SESSION_ID, A_ROOM_ID, RING)).isEqualTo(DeclineSend.TRANSIENT)
        val roomless = MatrixCallRooms(FakeMatrixClientProvider { Result.success(FakeMatrixClient()) }, InMemorySessionStore())
        assertThat(roomless.decline(A_SESSION_ID, A_ROOM_ID, RING)).isEqualTo(DeclineSend.REFUSED)
    }

    @Test
    fun `a refused decline's log names its kind and counts, never a user, a device or the error's text`() = runTest {
        roomsDeclining(Result.failure(SpiralDirectSendException.InsecureDevices(mapOf(BOB to listOf(BOBPAD, A_DEVICE_ID)))))
            .decline(A_SESSION_ID, A_ROOM_ID, RING)
        roomsDeclining(Result.failure(SpiralDirectSendException.IdentityViolations(listOf(BOB)))).decline(A_SESSION_ID, A_ROOM_ID, RING)
        roomsDeclining(Result.failure(IllegalStateException("refused for @bob:server.org on BOBPAD"))).decline(A_SESSION_ID, A_ROOM_ID, RING)
        assertThat(logs).containsAtLeast(
            "Declining the ring failed: InsecureDevices(users=1, devices=2)",
            "Declining the ring failed: IdentityViolations(users=1)",
            "Declining the ring failed: Failed",
        )
        logs.forEach { line ->
            assertThat(line).doesNotContain("@")
            assertThat(line).doesNotContain(BOBPAD.value)
            assertThat(line).doesNotContain(A_DEVICE_ID.value)
        }
    }

    @Test
    fun `a ring's state is the room's, as Rust reads it`() = runTest {
        val asked = mutableListOf<SpiralRtcRing>()
        val room = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                ringStateResult = {
                    asked += it
                    Result.success(SpiralRingState.ENDED)
                },
            ),
        )
        val ring = SpiralRtcRing(BOB, 42, RING)
        assertThat(MatrixCallRoom(room, A_DEVICE_ID).ringState(ring).getOrNull()).isEqualTo(SpiralRingState.ENDED)
        assertThat(asked).containsExactly(ring)
    }

    private companion object {
        val RING = EventId("\$ring1")
        val BOB = UserId("@bob:server.org")
        val BOBPAD = DeviceId("BOBPAD")
    }
}
