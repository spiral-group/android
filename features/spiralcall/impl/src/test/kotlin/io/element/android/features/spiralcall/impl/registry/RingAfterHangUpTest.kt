/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.session.PEER_USER
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import timber.log.Timber
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * The ring after a hang-up (RELEASE-1.0.5 «Android: the same ring after a hang-up»): for as long as it rings, every room update
 * asks Rust's ring state; Ended ends the ring as its caller's, anything else rings on. The decline of a ring keeps its ring's window.
 */
class RingAfterHangUpTest {
    @Test
    fun `a hang-up synced before the first read ends the ring at once, a missed call, from Rust's answer for this ring`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        room.ringState = { Result.success(SpiralRingState.ENDED) }
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.ringingId).isNull()
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
        assertThat(room.ringStatesAsked.first()).isEqualTo(SpiralRtcRing(UserId(PEER_USER), aRing().timestamp, EventId("\$ring1")))
    }

    @Test
    fun `a late push whose call ended ends at the SDK's room update that brings the end, though the room's info stays equal`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        r.registry.ring(aRing(lengthMs = 60_000))
        runCurrent()
        advanceTimeBy(2_000)
        assertThat(r.ringingId).isNotNull()
        // The sync brings the caller's emptied membership: the SDK says the room changed, its mapped info and call don't
        room.ringState = { Result.success(SpiralRingState.ENDED) }
        room.roomUpdates.emit(Unit)
        runCurrent()
        assertThat(r.ringingId).isNull()
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
    }

    /** The caller hangs up, and their assistant stays in the call for a while: to the room's info there is a call still. */
    @Test
    fun `the caller hangs up and their assistant stays, the ring stops as Rust says, a missed call`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        room.ringState = { Result.success(SpiralRingState.LIVE) }
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        room.ringState = { Result.success(SpiralRingState.ENDED) }
        room.roomUpdates.emit(Unit)
        runCurrent()
        assertThat(r.ringingId).isNull()
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `whoever joins or leaves the call while it rings, Rust is asked each time, and a live ring rings on`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        room.ringState = { Result.success(SpiralRingState.LIVE) }
        r.registry.ring(aRing())
        runCurrent()
        assertThat(room.ringStatesAsked).hasSize(1)
        repeat(3) {
            room.roomUpdates.emit(Unit)
            runCurrent()
        }
        assertThat(room.ringStatesAsked).hasSize(4)
        assertThat(r.ringingId).isNotNull()
    }

    @Test
    fun `a read that comes back after its ring ended ends nothing`() = runTest {
        val logs = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                logs += message
            }
        }
        Timber.plant(tree)
        try {
            val r = Registry(this)
            val room = r.rooms.rooms.getValue(ROOM)
            var reading: Continuation<Result<SpiralRingState>>? = null
            // A read that the ring's end can't cut short
            room.ringState = { suspendCoroutine { reading = it } }
            r.registry.ring(aRing())
            runCurrent()
            val id = r.ringingId!!
            val declined = async { r.registry.decline(id, aRing()) }
            runCurrent()
            declined.await()
            reading!!.resume(Result.success(SpiralRingState.ENDED))
            runCurrent()
            assertThat(logs).doesNotContain("The ring's caller left its call or the room after ringing")
            assertThat(r.missedEvents).isEmpty()
        } finally {
            Timber.uproot(tree)
        }
    }

    /** A push rings after 5 s though its call hasn't synced (Android 1.0.1): what the sync brings then ends it, once. */
    @Test
    fun `a ring that began before its room synced is missed once, and its push again neither rings nor misses it`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.presenter.shown).hasSize(1)
        // The same push while it rings
        r.registry.ring(aRing())
        runCurrent()
        room.ringState = { Result.success(SpiralRingState.ENDED) }
        room.roomUpdates.emit(Unit)
        room.roomUpdates.emit(Unit)
        runCurrent()
        r.registry.ring(aRing())
        advanceTimeBy(60_000)
        assertThat(r.presenter.shown).hasSize(1)
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `a ring that began before its room synced stops without a word when the sync shows my other device in the call`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        room.ringState = { Result.success(SpiralRingState.LIVE) }
        room.otherDevice.value = true
        advanceTimeBy(60_000)
        assertThat(r.ringingId).isNull()
        assertThat(r.missedEvents).isEmpty()
    }

    @Test
    fun `not synced yet rings on, asking again on every room update, until its own time`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        r.registry.ring(aRing(lengthMs = 30_000))
        runCurrent()
        room.otherDevice.value = null
        runCurrent()
        room.otherDevice.value = false
        runCurrent()
        assertThat(room.ringStatesAsked).hasSize(3)
        advanceTimeBy(29_000)
        assertThat(r.ringingId).isNotNull()
        advanceTimeBy(1_001)
        assertThat(r.ringingId).isNull()
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `a ring state that can't be read, or a live one not in the room's info yet, rings on`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        room.ringState = { Result.failure(IllegalStateException("store closed")) }
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        room.ringState = { Result.success(SpiralRingState.LIVE) }
        room.otherDevice.value = null
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        assertThat(r.missedEvents).isEmpty()
    }

    /** The caller's membership ran out, or its leave isn't here yet: only Rust tells the two from a hang-up. */
    @Test
    fun `a call that was seen and is gone from the room ends the ring only when Rust says so`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        room.ringState = { Result.success(SpiralRingState.LIVE) }
        r.registry.ring(aRing())
        runCurrent()
        room.ringState = { Result.success(SpiralRingState.NOT_SYNCED_YET) }
        room.roomUpdates.emit(Unit)
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        room.ringState = { Result.failure(IllegalStateException("store closed")) }
        room.roomUpdates.emit(Unit)
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        room.ringState = { Result.success(SpiralRingState.ENDED) }
        room.roomUpdates.emit(Unit)
        runCurrent()
        assertThat(r.ringingId).isNull()
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `a ring Rust can't place yet is answered all the same`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        r.registry.ring(aRing())
        runCurrent()
        room.roomUpdates.emit(Unit)
        runCurrent()
        val id = r.ringingId!!
        val answer = async { r.registry.answer(id) }
        runCurrent()
        assertThat(answer.await()).isEqualTo(CallStart.Started(id))
    }

    @Test
    fun `a read overtaken by the call showing up doesn't end the ring`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        val answer = CompletableDeferred<Result<SpiralRingState>>()
        room.ringState = { answer.await() }
        r.registry.ring(aRing())
        runCurrent()
        room.ringState = { Result.success(SpiralRingState.LIVE) }
        room.roomUpdates.emit(Unit)
        runCurrent()
        answer.complete(Result.success(SpiralRingState.ENDED))
        runCurrent()
        assertThat(r.ringingId).isNotNull()
    }

    @Test
    fun `a ring without its server time is refused`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing(timestamp = 0))
        runCurrent()
        assertThat(r.ringingId).isNull()
        assertThat(r.presenter.shown).isEmpty()
    }

    @Test
    fun `Decline of the ring that shows keeps its own window when a job goes on with it`() = runTest {
        val r = Registry(this)
        r.rooms.declineResult = { DeclineSend.TRANSIENT }
        r.registry.ring(aRing(lengthMs = 30_000))
        runCurrent()
        advanceTimeBy(10_000)
        val declined = async { r.registry.decline(r.ringingId!!, aRing()) }
        advanceTimeBy(9_000)
        assertThat(declined.await()).isFalse()
        // Tried at 10, 11, 13 and 17 s here; the job goes on until the ring's own end, 30 s after it came
        assertThat(r.rooms.declined).hasSize(4)
        val expected = DeclineRequest(ME, ROOM, EventId("\$ring1"), aRing().timestamp, deadlineElapsedMs = 30_000, callerId = UserId(PEER_USER))
        assertThat(r.declineWork).containsExactly(expected)
    }

    @Test
    fun `a later ring of the room stops the earlier ring's decline, and no job goes on with it`() = runTest {
        val r = Registry(this)
        r.rooms.declineResult = { DeclineSend.TRANSIENT }
        r.registry.ring(aRing())
        runCurrent()
        val declined = async { r.registry.decline(r.ringingId!!, aRing()) }
        runCurrent()
        r.registry.ring(aRing(eventId = "\$ring2", timestamp = aRing().timestamp + 1))
        advanceTimeBy(9_000)
        assertThat(declined.await()).isFalse()
        assertThat(r.rooms.declined).containsExactly(EventId("\$ring1"))
        assertThat(r.declineWork).isEmpty()
    }
}
