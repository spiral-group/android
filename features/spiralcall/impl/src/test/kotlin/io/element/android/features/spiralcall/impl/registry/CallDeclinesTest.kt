/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import androidx.work.ListenableWorker
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.session.PEER_USER
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * A ring's decline tried again while it still matters (RELEASE-1.0.5, iOS `CallKitService.sendDeclineCallEvent`): a transient
 * failure at 1, 2, 4, 8, 8… s while its ring's window lasts, its account is signed in and no later ring of its room came.
 */
class CallDeclinesTest {
    private val ringTs = 1_700_000_000_000

    private fun TestScope.declinesWith(rooms: FakeCallRooms) = CallDeclines(rooms, CallClock { testScheduler.currentTime })

    private fun request(deadline: Long = 30_000, room: RoomId = ROOM, ts: Long = ringTs, caller: UserId? = null) =
        DeclineRequest(ME, room, EventId("\$ring1"), ts, deadline, caller)

    private fun jobInput(deadline: Long, ts: Long = ringTs) = workDataOf(
        CallDeclineWorker.SESSION_ID to ME.value,
        CallDeclineWorker.ROOM_ID to ROOM.value,
        CallDeclineWorker.EVENT_ID to "\$ring1",
        CallDeclineWorker.RING_TIMESTAMP to ts,
        CallDeclineWorker.DEADLINE_ELAPSED_MS to deadline,
        CallDeclineWorker.CALLER_ID to PEER_USER,
    )

    /** The rooms' fake, failing every send for a reason that may pass, and the times of the tries. */
    private fun TestScope.transientRooms(tries: MutableList<Long>) = FakeCallRooms().apply {
        declineResult = {
            tries += currentTime
            DeclineSend.TRANSIENT
        }
    }

    @Test
    fun `a decline that didn't go out is tried again at 1, 2, 4, 8, 8 s and stops when its ring's window ends`() = runTest {
        val tries = mutableListOf<Long>()
        val end = declinesWith(transientRooms(tries)).send(request(deadline = 30_000))
        assertThat(end).isEqualTo(DeclineEnd.NO_LONGER_MATTERS)
        assertThat(tries).containsExactly(0L, 1_000L, 3_000L, 7_000L, 15_000L, 23_000L).inOrder()
    }

    @Test
    fun `a decline that goes out on a try again is sent`() = runTest {
        var tries = 0
        val rooms = FakeCallRooms().apply { declineResult = { if (++tries == 3) DeclineSend.SENT else DeclineSend.TRANSIENT } }
        assertThat(declinesWith(rooms).send(request())).isEqualTo(DeclineEnd.SENT)
        assertThat(currentTime).isEqualTo(3_000)
    }

    @Test
    fun `a refusal gives up after its one try`() = runTest {
        val rooms = FakeCallRooms().apply { declineResult = { DeclineSend.REFUSED } }
        assertThat(declinesWith(rooms).send(request())).isEqualTo(DeclineEnd.REFUSED)
        assertThat(rooms.declined).hasSize(1)
        assertThat(currentTime).isEqualTo(0)
    }

    @Test
    fun `its account signing out stops it`() = runTest {
        val tries = mutableListOf<Long>()
        val rooms = transientRooms(tries)
        rooms.declineResult = {
            tries += currentTime
            if (tries.size == 2) rooms.isSignedIn = false
            DeclineSend.TRANSIENT
        }
        assertThat(declinesWith(rooms).send(request())).isEqualTo(DeclineEnd.NO_LONGER_MATTERS)
        assertThat(tries).containsExactly(0L, 1_000L).inOrder()
    }

    @Test
    fun `a later ring of its room stops it, an equal one or another room's doesn't`() = runTest {
        val tries = mutableListOf<Long>()
        val rooms = transientRooms(tries)
        val declines = declinesWith(rooms)
        rooms.declineResult = {
            tries += currentTime
            when (tries.size) {
                // Its own ring, delivered again, and a later ring of another room and of another account in the same room
                1 -> declines.noteRing(ME, ROOM, ringTs)
                2 -> declines.noteRing(ME, OTHER_ROOM, ringTs + 10)
                3 -> declines.noteRing(SessionId("@other:spiral.test"), ROOM, ringTs + 10)
                4 -> declines.noteRing(ME, ROOM, ringTs + 1)
            }
            DeclineSend.TRANSIENT
        }
        assertThat(declines.send(request())).isEqualTo(DeclineEnd.NO_LONGER_MATTERS)
        assertThat(tries).containsExactly(0L, 1_000L, 3_000L, 7_000L).inOrder()
    }

    @Test
    fun `only the last 8 rooms' rings are kept`() = runTest {
        val tries = mutableListOf<Long>()
        val declines = declinesWith(transientRooms(tries))
        declines.noteRing(ME, ROOM, ringTs + 1)
        repeat(CallDeclines.RING_RECORDS) { declines.noteRing(ME, RoomId("!room$it:spiral.test"), ringTs) }
        // The room's later ring was let go: the decline runs to its window's end
        declines.send(request(deadline = 8_000))
        assertThat(tries).containsExactly(0L, 1_000L, 3_000L, 7_000L).inOrder()
    }

    @Test
    fun `a job whose window is further off than any ring lasts, as after a restart of the device, sends nothing`() = runTest {
        val tries = mutableListOf<Long>()
        assertThat(declinesWith(transientRooms(tries)).sendParked(request(deadline = 1_000_000))).isEqualTo(DeclineEnd.NO_LONGER_MATTERS)
        assertThat(tries).isEmpty()
    }

    @Test
    fun `a job run after its ring's window sends nothing, one within it sends`() = runTest {
        val rooms = FakeCallRooms()
        val declines = declinesWith(rooms)
        advanceTimeBy(40_000)
        runCallDecline(jobInput(deadline = 30_000), declines::sendParked)
        assertThat(rooms.declined).isEmpty()
        runCallDecline(jobInput(deadline = 60_000), declines::sendParked)
        assertThat(rooms.declined).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `a job for an account signed out, or a ring its room rang again after, sends nothing`() = runTest {
        val rooms = FakeCallRooms().apply { isSignedIn = false }
        assertThat(declinesWith(rooms).sendParked(request())).isEqualTo(DeclineEnd.NO_LONGER_MATTERS)
        val later = FakeCallRooms()
        val declines = declinesWith(later).apply { noteRing(ME, ROOM, ringTs + 1) }
        assertThat(declines.sendParked(request())).isEqualTo(DeclineEnd.NO_LONGER_MATTERS)
        assertThat(rooms.declined + later.declined).isEmpty()
    }

    @Test
    fun `the decline here is tried once whatever its window, as the person just declined`() = runTest {
        val tries = mutableListOf<Long>()
        declinesWith(transientRooms(tries)).send(request(deadline = 1_000_000))
        assertThat(tries).containsExactly(0L)
    }

    @Test
    fun `Rust saying the caller left stops the tries`() = runTest {
        val tries = mutableListOf<Long>()
        val rooms = transientRooms(tries)
        rooms.rooms.getValue(ROOM).ringState = { Result.success(SpiralRingState.ENDED) }
        assertThat(declinesWith(rooms).send(request(caller = UserId(PEER_USER)))).isEqualTo(DeclineEnd.NO_LONGER_MATTERS)
        assertThat(tries).containsExactly(0L)
        assertThat(rooms.rooms.getValue(ROOM).ringStatesAsked).containsExactly(SpiralRtcRing(UserId(PEER_USER), ringTs, EventId("\$ring1")))
    }

    @Test
    fun `a ring state that can't be read, or isn't over, keeps the tries going`() = runTest {
        val tries = mutableListOf<Long>()
        val rooms = transientRooms(tries)
        rooms.rooms.getValue(ROOM).ringState = { Result.failure(IllegalStateException("store closed")) }
        declinesWith(rooms).send(request(deadline = 8_000, caller = UserId(PEER_USER)))
        assertThat(tries).containsExactly(0L, 1_000L, 3_000L, 7_000L).inOrder()
    }

    @Test
    fun `the worker's run is a parked one, checked before its first try`() = runTest {
        val rooms = FakeCallRooms()
        advanceTimeBy(40_000)
        runParkedCallDecline(jobInput(deadline = 30_000), declinesWith(rooms))
        assertThat(rooms.declined).isEmpty()
    }

    @Test
    fun `a ring with no known server time whose first try outlasts the budget is sent once, by its job`() = runTest {
        val rooms = FakeCallRooms()
        var calls = 0
        rooms.declineResult = {
            calls++
            if (calls == 1) awaitCancellation() else DeclineSend.SENT
        }
        // The room still holds the forgotten ring's own server time
        val declines = declinesWith(rooms).apply { noteRing(ME, ROOM, ringTs) }
        assertThat(withTimeoutOrNull(8.seconds) { declines.send(request(ts = 0)) }).isNull()
        runParkedCallDecline(jobInput(deadline = 30_000, ts = 0), declines)
        assertThat(calls).isEqualTo(2)
        // A job's one try that doesn't go out isn't tried again
        val tries = mutableListOf<Long>()
        runParkedCallDecline(jobInput(deadline = 60_000, ts = 0), declinesWith(transientRooms(tries)))
        assertThat(tries).hasSize(1)
    }

    @Test
    fun `a ring whose server time isn't known is declined once, never again`() = runTest {
        val tries = mutableListOf<Long>()
        assertThat(declinesWith(transientRooms(tries)).send(request(ts = 0))).isEqualTo(DeclineEnd.NO_LONGER_MATTERS)
        assertThat(tries).containsExactly(0L)
    }

    @Test
    fun `the job goes on with its ring's server time and window, and malformed input sends nothing`() = runTest {
        val sent = mutableListOf<DeclineRequest>()
        val input = workDataOf(
            CallDeclineWorker.SESSION_ID to ME.value,
            CallDeclineWorker.ROOM_ID to ROOM.value,
            CallDeclineWorker.EVENT_ID to "\$ring1",
            CallDeclineWorker.RING_TIMESTAMP to ringTs,
            CallDeclineWorker.DEADLINE_ELAPSED_MS to 30_000L,
            CallDeclineWorker.CALLER_ID to PEER_USER,
        )
        val send: suspend (DeclineRequest) -> DeclineEnd = {
            sent += it
            DeclineEnd.SENT
        }
        assertThat(runCallDecline(input, send)).isEqualTo(ListenableWorker.Result.success())
        assertThat(sent).containsExactly(request(deadline = 30_000, caller = UserId(PEER_USER)))
        val noTime = workDataOf(CallDeclineWorker.SESSION_ID to ME.value, CallDeclineWorker.ROOM_ID to ROOM.value, CallDeclineWorker.EVENT_ID to "\$ring1")
        assertThat(runCallDecline(noTime, send)).isEqualTo(ListenableWorker.Result.success())
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `the job's request carries what the worker reads`() {
        val data = CallDeclineRequestBuilder(request(deadline = 30_000)).request().workSpec.input
        assertThat(data.getLong(CallDeclineWorker.RING_TIMESTAMP, -1)).isEqualTo(ringTs)
        assertThat(data.getLong(CallDeclineWorker.DEADLINE_ELAPSED_MS, -1)).isEqualTo(30_000)
        assertThat(data.getString(CallDeclineWorker.EVENT_ID)).isEqualTo("\$ring1")
    }
}
