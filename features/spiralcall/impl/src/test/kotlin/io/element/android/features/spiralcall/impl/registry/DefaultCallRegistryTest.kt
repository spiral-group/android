/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.impl.session.OWN_IDENTITY
import io.element.android.features.spiralcall.impl.session.OWN_USER
import io.element.android.features.spiralcall.impl.session.PEER_USER
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/** The registry's ring (K1–K3 § 6.3 rows 1–9) and its calls (§ 6.5), on the core's slots with every port faked. */
class DefaultCallRegistryTest {
    // region Row 1: the clock

    @Test
    fun `a ring lasts its event's own time, whatever this phone's clock says, with a wake lock and a 5 s backstop`() = runTest {
        val r = Registry(this)
        // The event says 30 s; the test's clock is nowhere near the event's timestamps
        r.registry.ring(aRing(timestamp = 42, lengthMs = 30_000))
        runCurrent()
        val shown = r.presenter.shown.single()
        assertThat(shown.remainingMs).isEqualTo(30_000)
        assertThat(shown.deadline).isEqualTo(currentTime + 30_000)
        assertThat(shown.waiting).isFalse()
        assertThat(r.wakeLock.heldFor).isEqualTo(35.seconds)
        assertThat(r.foreground.hasRingingCall.value).isTrue()
    }

    @Test
    fun `a ring is capped at 90 s`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing(lengthMs = 600_000))
        runCurrent()
        assertThat(r.presenter.shown.single().remainingMs).isEqualTo(90_000)
    }

    @Test
    fun `a ring already over is a missed call, never shown, and never sets hasRingingCall`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing(lengthMs = 0))
        runCurrent()
        assertThat(r.presenter.shown).isEmpty()
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
        assertThat(r.foreground.hasRingingCall.value).isFalse()
    }

    @Test
    fun `a ring that times out is a missed call, cleared, flag down, wake lock let go`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        advanceTimeBy(30_001)
        assertThat(r.presenter.cleared).containsExactly(id)
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
        assertThat(r.foreground.hasRingingCall.value).isFalse()
        assertThat(r.wakeLock.heldFor).isNull()
    }

    @Test
    fun `a ring for a signed-out account doesn't ring`() = runTest {
        val r = Registry(this)
        r.rooms.isSignedIn = false
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.presenter.shown).isEmpty()
        assertThat(r.missedEvents).isEmpty()
    }

    @Test
    fun `the same push twice rings once`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.presenter.shown).hasSize(1)
    }

    // endregion

    // region Row 2: one timer per ring

    @Test
    fun `a ring declined on another device takes its timer along, the next ring lives its own time (S14)`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing(eventId = "\$a"))
        runCurrent()
        advanceTimeBy(10_000)
        r.rooms.rooms.getValue(ROOM).roomDeclines.emit(UserId(OWN_USER))
        runCurrent()
        assertThat(r.ringingId).isNull()
        // Declined elsewhere is no missed call
        assertThat(r.missedEvents).isEmpty()

        r.registry.ring(aRing(eventId = "\$b", room = OTHER_ROOM))
        runCurrent()
        val b = r.ringingId!!
        // Past where the first ring's timer would have gone off
        advanceTimeBy(25_000)
        assertThat(r.ringingId).isEqualTo(b)
        assertThat(r.missedEvents).isEmpty()
        advanceTimeBy(6_000)
        assertThat(r.missedEvents).containsExactly(EventId("\$b"))
    }

    @Test
    fun `a decline by somebody else isn't mine`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        r.rooms.rooms.getValue(ROOM).roomDeclines.emit(UserId(PEER_USER))
        runCurrent()
        assertThat(r.ringingId).isNotNull()
    }

    // endregion

    // region Row 3: the ring's call, live or over as Rust says

    @Test
    fun `a room not synced yet can't say, the ring waits for the call, and ends when the caller gives up`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        r.registry.ring(aRing())
        runCurrent()
        advanceTimeBy(5_000)
        assertThat(r.ringingId).isNotNull()

        room.ringState = { Result.success(SpiralRingState.LIVE) }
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
    fun `a room found after its ring ended is never watched`() = runTest {
        val r = Registry(this)
        r.rooms.openDelay = 40.seconds
        r.registry.ring(aRing())
        runCurrent()
        advanceTimeBy(41_000)
        val room = r.rooms.rooms.getValue(ROOM)
        assertThat(room.isCollected).isFalse()
        assertThat(room.isClosed).isTrue()
    }

    @Test
    fun `answered on another device of mine, the ring stops, no missed call`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        r.rooms.rooms.getValue(ROOM).otherDevice.value = true
        runCurrent()
        assertThat(r.ringingId).isNull()
        assertThat(r.missedEvents).isEmpty()
    }

    // endregion

    // region Row 4: «mine» means this device (ANDROID-PLAN K3)

    @Test
    fun `a redial while my call there still ends, my own membership is no answer elsewhere`() = runTest {
        val r = Registry(this)
        startAndHangUp(r)
        r.registry.ring(aRing(eventId = "\$redial"))
        runCurrent()
        // This account is in the room's call, but only by this device's own membership
        assertThat(r.rooms.rooms.getValue(ROOM).otherDevice.value).isFalse()
        r.rooms.rooms.getValue(ROOM).roomUpdates.emit(Unit)
        runCurrent()
        assertThat(r.ringingId).isNotNull()
    }

    // The 30 s grace is gone: a membership that lingers longer (a leave that failed to land) answers nothing either
    @Test
    fun `my own membership lingering long after my call ended never silences a ring`() = runTest {
        val r = Registry(this)
        startAndHangUp(r)
        advanceTimeBy(10 * 60_000)
        assertThat(r.registry.calls.value).isEmpty()
        r.registry.ring(aRing(eventId = "\$redial"))
        runCurrent()
        assertThat(r.ringingId).isNotNull()
    }

    @Test
    fun `a redial right after my call there ended stops once another device of mine answers, no missed call`() = runTest {
        val r = Registry(this)
        startAndHangUp(r)
        advanceTimeBy(5_000)
        val room = r.rooms.rooms.getValue(ROOM)
        r.registry.ring(aRing(eventId = "\$redial"))
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        room.otherDevice.value = true
        runCurrent()
        assertThat(r.ringingId).isNull()
        assertThat(r.missedEvents).isEmpty()
    }

    // A failure is not an answer: memberships that can't be read neither stop the ring nor say the caller left
    @Test
    fun `a ring whose memberships can't be read rings on`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        r.rooms.rooms.getValue(ROOM).otherDevice.value = null
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        advanceTimeBy(31_000)
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `a call's voices are read through the registry while it has a session, and are silence before and after`() = runTest {
        val r = Registry(this)
        val id = anId()
        val voices = r.registry.voiceLevelsOf(id)
        assertThat(voices.loudest).isEqualTo(0.0)
        val started = async { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        started.await()
        advanceTimeBy(1_000)
        r.sessions.transports.getValue(id).levels = mapOf(OWN_IDENTITY to 0.1)
        assertThat(voices.levelOf(OWN_USER)).isEqualTo(0.1)
        assertThat(voices.loudest).isEqualTo(0.1)
        assertThat(r.registry.voiceLevelsOf("another").loudest).isEqualTo(0.0)
        r.registry.hangUp(id)
        advanceTimeBy(5_000)
        assertThat(r.registry.session(id)).isNull()
        assertThat(voices.levelOf(OWN_USER)).isEqualTo(0.0)
        assertThat(voices.loudest).isEqualTo(0.0)
    }

    /** An outgoing call in [ROOM], hung up: it is in `ending` for its end tone's 650 ms. */
    private suspend fun TestScope.startAndHangUp(r: Registry): String {
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val id = (started.await() as CallStart.Started).id
        advanceTimeBy(1_000)
        r.registry.hangUp(id)
        runCurrent()
        assertThat(r.registry.slots.value.ending).contains(id)
        return id
    }

    // endregion

    // region Rows 5 and 9: declines

    @Test
    fun `Decline sends the decline and takes the ring down`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val declined = async { r.registry.decline(id, aRing()) }
        runCurrent()
        assertThat(declined.await()).isTrue()
        assertThat(r.rooms.declined).containsExactly(EventId("\$ring1"))
        assertThat(r.presenter.cleared).contains(id)
        assertThat(r.missedEvents).isEmpty()
    }

    @Test
    fun `after the process died, the intent's ring is declined from its own data`() = runTest {
        val r = Registry(this)
        val declined = async { r.registry.decline("a ring of the dead process", aRing()) }
        runCurrent()
        assertThat(declined.await()).isTrue()
        assertThat(r.rooms.declined).containsExactly(EventId("\$ring1"))
        assertThat(r.presenter.clearedAny).isEqualTo(1)
    }

    @Test
    fun `a decline still being tried after 8 s goes on in a job, with its ring's server time and window`() = runTest {
        val r = Registry(this)
        r.rooms.declineResult = {
            delay(20_000)
            DeclineSend.SENT
        }
        val declined = async { r.registry.decline("dead", aRing()) }
        advanceTimeBy(9_000)
        assertThat(declined.await()).isFalse()
        // A ring of a process that died: its own time isn't known here, so any ring's 90 s from the decline
        val expected = DeclineRequest(ME, ROOM, EventId("\$ring1"), aRing().timestamp, deadlineElapsedMs = 90_000, callerId = UserId(PEER_USER))
        assertThat(r.declineWork).containsExactly(expected)
    }

    @Test
    fun `a decline that didn't go out is tried again after 1 s`() = runTest {
        val r = Registry(this)
        var tries = 0
        r.rooms.declineResult = { if (++tries == 2) DeclineSend.SENT else DeclineSend.TRANSIENT }
        val declined = async { r.registry.decline("dead", aRing()) }
        advanceTimeBy(1_001)
        assertThat(declined.await()).isTrue()
        assertThat(tries).isEqualTo(2)
        assertThat(r.declineWork).isEmpty()
    }

    @Test
    fun `a swipe before the ring's end is a decline`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val deadline = r.presenter.shown.single().deadline
        advanceTimeBy(10_000)
        val done = async { r.registry.dismissed(id, aRing(), deadline) }
        runCurrent()
        done.await()
        assertThat(r.rooms.declined).containsExactly(EventId("\$ring1"))
        assertThat(r.missedEvents).isEmpty()
    }

    @Test
    fun `a swipe at the ring's end is its timeout, missed, nothing declined`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val deadline = r.presenter.shown.single().deadline
        advanceTimeBy(30_000)
        val done = async { r.registry.dismissed(id, aRing(), deadline) }
        runCurrent()
        done.await()
        assertThat(r.rooms.declined).isEmpty()
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `a swipe after the process died, past the deadline, sends nothing`() = runTest {
        val r = Registry(this)
        advanceTimeBy(60_000)
        r.registry.dismissed("dead", aRing(), deadlineElapsedMs = 1_000)
        runCurrent()
        assertThat(r.rooms.declined).isEmpty()
        assertThat(r.missedEvents).isEmpty()
    }

    // endregion

    // region Calls

    @Test
    fun `answering starts the service first, then joins, the call is active and the ring is down`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val answer = async { r.registry.answer(id) }
        runCurrent()
        assertThat(answer.await()).isEqualTo(CallStart.Started(id))
        assertThat(r.service.started).containsExactly(id)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(id)
        assertThat(r.presenter.cleared).contains(id)
        assertThat(r.foreground.hasRingingCall.value).isFalse()
        // An answer joins without a word
        assertThat(r.sessions.rtcs.getValue(id).joins.single().notificationType).isNull()
    }

    @Test
    fun `a refused service answers nothing, the ring goes on so another device can`() = runTest {
        val r = Registry(this)
        r.service.startResult = false
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val answer = async { r.registry.answer(id) }
        runCurrent()
        assertThat(answer.await()).isEqualTo(CallStart.ServiceRefused)
        assertThat(r.ringingId).isEqualTo(id)
        assertThat(r.sessions.rtcs).isEmpty()
    }

    @Test
    fun `an answer whose room is gone is given up, its service let go, nothing active`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { _ -> false }
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val answer = async { r.registry.answer(id) }
        runCurrent()
        assertThat(answer.await()).isEqualTo(CallStart.Gone)
        assertThat(r.service.dropped).containsExactly(id)
        assertThat(r.registry.slots.value.accepted).isNull()
        assertThat(r.registry.slots.value.active).isNull()
    }

    @Test
    fun `no call starts during a phone call`() = runTest {
        val r = Registry(this)
        r.audio.isPhoneCallActive.value = true
        assertThat(r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO)).isEqualTo(CallStart.PhoneCallActive)
        assertThat(r.service.started).isEmpty()
    }

    @Test
    fun `an outgoing call whose service is refused frees what it opened`() = runTest {
        val r = Registry(this)
        r.service.startResult = false
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        assertThat(started.await()).isEqualTo(CallStart.ServiceRefused)
        assertThat(r.sessions.discarded).hasSize(1)
        assertThat(r.registry.slots.value.active).isNull()
    }

    @Test
    fun `a call opened while nobody can see its screen starts with the camera paused, and the camera comes when it shows`() = runTest {
        val r = Registry(this)
        r.registry.callScreenStarted()
        r.registry.callScreenStopped(isRecreating = false)
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.VIDEO) }
        runCurrent()
        assertThat(started.await()).isInstanceOf(CallStart.Started::class.java)
        advanceTimeBy(1_000)
        assertThat(r.sessions.log.entries).doesNotContain("camera:true")

        r.registry.callScreenStarted()
        advanceTimeBy(1_000)
        assertThat(r.sessions.log.entries).contains("camera:true")

        r.registry.callScreenStopped(isRecreating = false)
        advanceTimeBy(1_000)
        assertThat(r.sessions.log.entries.last { it.startsWith("camera:") }).isEqualTo("camera:false")
    }

    @Test
    fun `a recreated screen's stop is no pause, and a real stop after it is`() = runTest {
        val r = Registry(this)
        r.registry.callScreenStarted()
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.VIDEO) }
        runCurrent()
        started.await()
        advanceTimeBy(1_000)

        r.registry.callScreenStopped(isRecreating = true)
        r.registry.callScreenStarted()
        advanceTimeBy(1_000)
        assertThat(r.sessions.log.entries).doesNotContain("camera:false")

        r.registry.callScreenStopped(isRecreating = false)
        advanceTimeBy(1_000)
        assertThat(r.sessions.log.entries).contains("camera:false")
    }

    @Test
    fun `a closing screen's late stop never pauses the camera of the screen already showing`() = runTest {
        val r = Registry(this)
        r.registry.callScreenStarted()
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.VIDEO) }
        runCurrent()
        started.await()
        advanceTimeBy(1_000)
        // Minimised to the bar, then the bar tapped at once: the new screen starts before the old one's stop arrives
        r.registry.callScreenStarted()
        r.registry.callScreenStopped(isRecreating = false)
        advanceTimeBy(1_000)

        assertThat(r.sessions.log.entries).doesNotContain("camera:false")
    }

    @Test
    fun `an outgoing call rings out, shows in calls, and leaves calls once torn down`() = runTest {
        val r = Registry(this)
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.VIDEO) }
        runCurrent()
        val id = (started.await() as CallStart.Started).id
        advanceTimeBy(1_000)
        val snapshot = r.registry.calls.value.getValue(id)
        assertThat(snapshot.state.state).isEqualTo(CallState.RINGING)
        assertThat(snapshot.media).isEqualTo(CallMedia.VIDEO)
        r.registry.hangUp(id)
        advanceTimeBy(5_000)
        assertThat(r.registry.calls.value).isEmpty()
        assertThat(r.registry.slots.value.active).isNull()
        assertThat(r.registry.slots.value.ending).isEmpty()
    }

    @Test
    fun `a start that fails with nothing to leave is let go at once, and its end stays readable for its screen`() = runTest {
        val r = Registry(this)
        r.sessions.join = {
            delay(20_000)
            Result.failure(SpiralRtcJoinException.TimedOut())
        }
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val id = (started.await() as CallStart.Started).id
        advanceTimeBy(20_001)
        runCurrent()
        assertThat(r.registry.calls.value).isEmpty()
        assertThat(r.registry.slots.value.active).isNull()
        val ended = r.registry.ended.value.getValue(id)
        assertThat(ended.state.state).isEqualTo(CallState.ENDED)
        assertThat(ended.state.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
    }

    @Test
    fun `a ninth end lets the oldest kept one go`() = runTest {
        val r = Registry(this)
        r.sessions.join = { Result.failure(SpiralRtcJoinException.TimedOut()) }
        val ids = (1..9).map {
            val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
            runCurrent()
            (started.await() as CallStart.Started).id.also { advanceTimeBy(1_000) }
        }
        assertThat(r.registry.ended.value.keys).containsExactlyElementsIn(ids.drop(1))
    }

    @Test
    fun `sign-out keeps no end of the account's calls, neither one already over nor one it ends`() = runTest {
        val r = Registry(this)
        r.sessions.join = { Result.failure(SpiralRtcJoinException.TimedOut()) }
        val failed = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val failedId = (failed.await() as CallStart.Started).id
        advanceTimeBy(1_000)
        assertThat(r.registry.ended.value).containsKey(failedId)
        r.sessions.join = null
        val live = async { r.registry.start(anId(), ME, OTHER_ROOM, CallMedia.AUDIO) }
        runCurrent()
        live.await()
        val signOut = async { r.sessionObserver.onSessionDeleted(OWN_USER) }
        advanceTimeBy(5_000)
        signOut.await()
        assertThat(r.registry.calls.value).isEmpty()
        assertThat(r.registry.ended.value).isEmpty()
        advanceTimeBy(60_000)
        assertThat(r.registry.ended.value).isEmpty()
    }

    @Test
    fun `a ring during a call is a quiet waiting ring`() = runTest {
        val r = Registry(this)
        val started = async { r.registry.start(anId(), ME, OTHER_ROOM, CallMedia.AUDIO) }
        runCurrent()
        started.await()
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.presenter.shown.single().waiting).isTrue()
    }

    @Test
    fun `sign-out ends every call and ring`() = runTest {
        val r = Registry(this)
        val started = async { r.registry.start(anId(), ME, OTHER_ROOM, CallMedia.AUDIO) }
        runCurrent()
        started.await()
        r.registry.ring(aRing())
        runCurrent()
        val signOut = async { r.sessionObserver.onSessionDeleted(OWN_USER) }
        advanceTimeBy(5_000)
        signOut.await()
        assertThat(r.registry.slots.value.ringing).isNull()
        assertThat(r.registry.slots.value.active).isNull()
        assertThat(r.registry.calls.value).isEmpty()
    }

    @Test
    fun `swiping the app away hangs up`() = runTest {
        val r = Registry(this)
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        started.await()
        r.service.taskRemoved.emit(Unit)
        advanceTimeBy(5_000)
        assertThat(r.registry.calls.value).isEmpty()
    }

    @Test
    fun `a ring kept for a held call is missed when its time is over, not when the call ends`() = runTest {
        val r = Registry(this)
        // A call in ROOM, then another one in OTHER_ROOM answered over it: ROOM's call is held
        r.registry.ring(aRing(eventId = "\$first"))
        runCurrent()
        val first = r.ringingId!!
        async { r.registry.answer(first) }.also { runCurrent() }.await()
        advanceTimeBy(1_000)
        r.registry.ring(aRing(eventId = "\$second", room = OTHER_ROOM))
        runCurrent()
        val second = r.ringingId!!
        async { r.registry.answer(second) }.also { runCurrent() }.await()
        advanceTimeBy(1_000)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(first)
        // The held call's peer rings again before this device saw them leave: kept, not shown. Shorter than the held answer's
        // 10 s wait for its peer, so the held call is still there when the kept ring's time is over
        r.registry.ring(aRing(eventId = "\$again", lengthMs = 5_000))
        runCurrent()
        assertThat(r.registry.slots.value.keptRings).hasSize(1)
        advanceTimeBy(5_001)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(first)
        assertThat(r.registry.slots.value.keptRings).isEmpty()
        assertThat(r.missedEvents).contains(EventId("\$again"))
        assertThat(r.missed.duringCall).contains(EventId("\$again"))
    }

    // endregion

    // region K3b review

    @Test
    fun `an answer whose screen goes away while it opens runs on to its end, the call registered`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { _ ->
            delay(5_000)
            true
        }
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        // Accept, then the screen is gone (Back, a recreation): its wait is cancelled, the answer isn't
        val screen = launch { r.registry.answer(id) }
        runCurrent()
        screen.cancel()
        advanceTimeBy(6_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(id)
        assertThat(r.registry.slots.value.accepted).isNull()
        assertThat(r.service.dropped).isEmpty()
    }

    @Test
    fun `an answer whose screen went away, then whose room is gone, gives back the slot and the service`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { _ ->
            delay(5_000)
            false
        }
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val screen = launch { r.registry.answer(id) }
        runCurrent()
        screen.cancel()
        advanceTimeBy(6_000)
        assertThat(r.registry.slots.value.accepted).isNull()
        assertThat(r.registry.slots.value.active).isNull()
        assertThat(r.service.dropped).containsExactly(id)
        // The room's later rings ring again: nothing keeps them for an answer that's gone
        r.registry.ring(aRing(eventId = "\$again"))
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        assertThat(r.registry.slots.value.keptRings).isEmpty()
    }

    @Test
    fun `an outgoing call whose screen goes away while it starts still starts`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { _ ->
            delay(5_000)
            true
        }
        val id = anId()
        val screen = launch { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        screen.cancel()
        advanceTimeBy(6_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(id)
        assertThat(r.registry.calls.value).containsKey(id)
    }

    @Test
    fun `an earlier ring's caller gone in a room never answers for a later ring there`() = runTest {
        val r = Registry(this)
        val room = r.rooms.rooms.getValue(ROOM)
        r.registry.ring(aRing(eventId = "\$first"))
        runCurrent()
        room.ringState = { Result.success(SpiralRingState.ENDED) }
        room.roomUpdates.emit(Unit)
        runCurrent()
        assertThat(r.ringingId).isNull()
        // The peer calls again; this ring's room isn't read yet when the person answers
        room.ringState = { Result.success(SpiralRingState.LIVE) }
        r.rooms.openDelay = 10.seconds
        r.registry.ring(aRing(eventId = "\$second"))
        runCurrent()
        val second = r.ringingId!!
        val answer = async { r.registry.answer(second) }
        runCurrent()
        assertThat(answer.await()).isEqualTo(CallStart.Started(second))
    }

    @Test
    fun `an answer given up for a later one is refused at its register, its service and room let go`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing(eventId = "\$a"))
        runCurrent()
        val a = r.ringingId!!
        r.sessions.opens = { id ->
            if (id == a) delay(5_000)
            true
        }
        val first = async { r.registry.answer(a) }
        runCurrent()
        r.registry.ring(aRing(eventId = "\$b", room = OTHER_ROOM))
        runCurrent()
        val b = r.ringingId!!
        val second = async { r.registry.answer(b) }
        runCurrent()
        assertThat(second.await()).isEqualTo(CallStart.Started(b))
        advanceTimeBy(6_000)
        assertThat(first.await()).isEqualTo(CallStart.Gone)
        assertThat(r.sessions.discarded).containsExactly(a)
        assertThat(r.service.dropped).containsExactly(a)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(b)
    }

    @Test
    fun `declining a ring that became a call sends nothing`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        async { r.registry.answer(id) }.also { runCurrent() }.await()
        val declined = async { r.registry.decline(id, aRing()) }
        runCurrent()
        declined.await()
        assertThat(r.rooms.declined).isEmpty()
        assertThat(r.registry.slots.value.active?.id).isEqualTo(id)
    }

    @Test
    fun `Accept on a notification its process outlived takes the notification down`() = runTest {
        val r = Registry(this)
        val answer = async { r.registry.answer("a ring of the dead process") }
        runCurrent()
        assertThat(answer.await()).isEqualTo(CallStart.Gone)
        assertThat(r.presenter.clearedAny).isEqualTo(1)
        assertThat(r.service.started).isEmpty()
    }

    @Test
    fun `the room's call button knows the active call, and its end`() = runTest {
        val r = Registry(this)
        val id = anId()
        async { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()
        assertThat(r.currentCall.calls.last()).isEqualTo(io.element.android.features.call.api.CurrentCall.RoomCall(ROOM))
        r.registry.hangUp(id)
        advanceTimeBy(5_000)
        assertThat(r.currentCall.calls.last()).isEqualTo(io.element.android.features.call.api.CurrentCall.None)
    }

    @Test
    fun `a decline or a hang-up for another id changes nothing (upstream's rules)`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        r.registry.hangUp("another")
        r.registry.dismissed("another", null, deadlineElapsedMs = Long.MAX_VALUE)
        runCurrent()
        assertThat(r.ringingId).isEqualTo(id)
        assertThat(r.rooms.declined).isEmpty()
    }

    @Test
    fun `a ring whose session or room can't be found still rings and times out (upstream's rules)`() = runTest {
        val r = Registry(this)
        r.rooms.rooms.clear()
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        advanceTimeBy(30_001)
        assertThat(r.missedEvents).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `the rings the slots no longer know are forgotten`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        advanceTimeBy(30_001)
        // Answering the ring that timed out finds nothing to answer
        assertThat(async { r.registry.answer(r.presenter.shown.single().call.id) }.also { runCurrent() }.await()).isEqualTo(CallStart.Gone)
    }

    // endregion

    // region Scoped check

    @Test
    fun `a recreated ring screen asking again joins the answer under way, and one answered already opens its call`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { _ ->
            delay(5_000)
            true
        }
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val first = async { r.registry.answer(id) }
        runCurrent()
        val second = async { r.registry.answer(id) }
        advanceTimeBy(6_000)
        assertThat(first.await()).isEqualTo(CallStart.Started(id))
        assertThat(second.await()).isEqualTo(CallStart.Started(id))
        assertThat(r.sessions.opened).containsExactly(id)
        assertThat(async { r.registry.answer(id) }.also { runCurrent() }.await()).isEqualTo(CallStart.Started(id))
    }

    @Test
    fun `a ring screen of a ring the registry doesn't know takes its notification down, and leaves a known one alone`() = runTest {
        val r = Registry(this)
        r.registry.clearUnknownRing("of a dead process")
        assertThat(r.presenter.clearedAny).isEqualTo(1)
        r.registry.ring(aRing())
        runCurrent()
        r.registry.clearUnknownRing("another")
        assertThat(r.presenter.clearedAny).isEqualTo(1)
    }

    @Test
    fun `a double tap on Call starts one call`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { _ ->
            delay(1_000)
            true
        }
        val first = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        val second = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        advanceTimeBy(2_000)
        assertThat(second.await()).isEqualTo(first.await())
        assertThat(r.sessions.opened).hasSize(1)
        assertThat(r.registry.calls.value).hasSize(1)
    }

    @Test
    fun `Call or Join in the room of the call that is on opens that call, nothing replaced`() = runTest {
        val r = Registry(this)
        val id = anId()
        async { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()
        val again = async { r.registry.start(anId(), ME, ROOM, CallMedia.VIDEO) }
        runCurrent()
        assertThat(again.await()).isEqualTo(CallStart.Started(id))
        assertThat(r.sessions.opened).containsExactly(id)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(id)
    }

    @Test
    fun `a step that throws ends the start as gone, its call taken out of everything, and the app goes on`() = runTest {
        val r = Registry(this)
        r.service.followThrows = IllegalStateException("drawn badly")
        val id = anId()
        val start = async { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }
        advanceTimeBy(5_000)
        assertThat(start.await()).isEqualTo(CallStart.Gone)
        assertThat(r.registry.calls.value).isEmpty()
        assertThat(r.registry.slots.value.active).isNull()
        assertThat(r.service.dropped).containsExactly(id)
    }

    @Test
    fun `an open that never returns is given up after its bound, the ring screen not left waiting`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { _ ->
            delay(Long.MAX_VALUE)
            true
        }
        r.registry.ring(aRing())
        runCurrent()
        val id = r.ringingId!!
        val answer = async { r.registry.answer(id) }
        advanceTimeBy(21_000)
        // Over within the bound, not whenever the open might return
        assertThat(answer.isCompleted).isTrue()
        assertThat(answer.await()).isEqualTo(CallStart.Gone)
        assertThat(r.service.dropped).containsExactly(id)
    }

    @Test
    fun `a start its screen gave up registers nothing, unless its room is called again`() = runTest {
        val r = Registry(this)
        val gates = mutableMapOf<String, CompletableDeferred<Boolean>>()
        r.sessions.opens = { id -> gates[id]?.await() ?: true }
        val given = anId().also { gates[it] = CompletableDeferred() }
        val first = async { r.registry.start(given, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        r.registry.abandonStart(given)
        runCurrent()
        gates.getValue(given).complete(true)
        runCurrent()
        assertThat(first.await()).isEqualTo(CallStart.Gone)
        assertThat(r.registry.slots.value.active).isNull()
        assertThat(r.sessions.discarded).containsExactly(given)
        // Given up, then its room called again before its open returned: the call goes on
        val again = anId().also { gates[it] = CompletableDeferred() }
        val second = async { r.registry.start(again, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        r.registry.abandonStart(again)
        runCurrent()
        val third = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        gates.getValue(again).complete(true)
        runCurrent()
        assertThat(second.await()).isEqualTo(CallStart.Started(again))
        assertThat(third.await()).isEqualTo(CallStart.Started(again))
        assertThat(r.registry.slots.value.active?.id).isEqualTo(again)
    }

    // The latest ask goes back only to the newest one still under way: an open of a call that is on stops it there
    @Test
    fun `a failed Call gives the latest ask back to the call opened before it, not past it to an answer`() = runTest {
        val r = Registry(this)
        val gates = mutableMapOf<String, CompletableDeferred<Boolean>>()
        r.sessions.opens = { id -> gates[id]?.await() ?: true }
        val onCall = anId()
        async { r.registry.start(onCall, ME, OTHER_ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()
        r.registry.ring(aRing())
        runCurrent()
        val ringId = r.ringingId!!
        gates[ringId] = CompletableDeferred()
        val answer = async { r.registry.answer(ringId) }
        runCurrent()
        r.registry.opened(onCall)
        runCurrent()
        val failing = anId().also { gates[it] = CompletableDeferred() }
        val start = async { r.registry.start(failing, ME, RoomId("!third:spiral.test"), CallMedia.AUDIO) }
        runCurrent()
        gates.getValue(failing).complete(false)
        runCurrent()
        gates.getValue(ringId).complete(true)
        runCurrent()
        assertThat(start.await()).isEqualTo(CallStart.Gone)
        assertThat(answer.await()).isEqualTo(CallStart.Gone)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(onCall)
    }

    // Check of a fix: a ring that ends while the answer reads whether its room is a DM is answered by nothing
    @Test
    fun `a ring that ends while its answer looks up the room starts no service and asks for nothing`() = runTest {
        val r = Registry(this)
        r.rooms.isDmDelay = 1.seconds
        r.registry.ring(aRing())
        runCurrent()
        val ringId = r.ringingId!!
        val answer = async { r.registry.answer(ringId) }
        runCurrent()
        r.registry.decline(ringId, null)
        advanceTimeBy(2_000)
        assertThat(answer.await()).isEqualTo(CallStart.Gone)
        assertThat(r.service.started).isEmpty()
        assertThat(r.registry.slots.value.accepted).isNull()
    }

    @Test
    fun `a room that never says whether it is a DM holds an answer back for 2 s at most`() = runTest {
        val r = Registry(this)
        // A room this phone hasn't synced, with no network: the lookup waits for the whole room list
        r.rooms.isDmDelay = 1.days
        r.registry.ring(aRing())
        runCurrent()
        val ringId = r.ringingId!!
        val answer = async { r.registry.answer(ringId) }
        advanceTimeBy(1_999)
        assertThat(answer.isCompleted).isFalse()
        advanceTimeBy(2)
        assertThat(answer.await()).isEqualTo(CallStart.Started(ringId))
        assertThat(r.registry.slots.value.active?.id).isEqualTo(ringId)
    }

    // Check of a fix: End after the start registered, before its screen was told, hangs that call up
    @Test
    fun `a start left after it registered, before its screen showed it, hangs up`() = runTest {
        val r = Registry(this)
        val id = anId()
        assertThat(async { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()).isEqualTo(CallStart.Started(id))
        r.registry.abandonStart(id)
        runCurrent()
        assertThat(r.registry.slots.value.ending).contains(id)
        advanceTimeBy(5_000)
        assertThat(r.registry.calls.value).isEmpty()
        assertThat(r.registry.slots.value.active).isNull()
    }

    @Test
    fun `a start left that was a Join of the call that is on leaves that call alone`() = runTest {
        val r = Registry(this)
        val onCall = anId()
        async { r.registry.start(onCall, ME, ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()
        val join = anId()
        assertThat(async { r.registry.start(join, ME, ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()).isEqualTo(CallStart.Started(onCall))
        r.registry.abandonStart(join)
        advanceTimeBy(5_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(onCall)
        assertThat(r.registry.slots.value.ending).isEmpty()
    }

    @Test
    fun `a room called again after its start came to nothing starts afresh`() = runTest {
        val r = Registry(this)
        val failed = anId()
        r.sessions.opens = { id -> id != failed }
        assertThat(async { r.registry.start(failed, ME, ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()).isEqualTo(CallStart.Gone)
        val again = anId()
        assertThat(async { r.registry.start(again, ME, ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()).isEqualTo(CallStart.Started(again))
    }

    @Test
    fun `a start's outcome is kept for the last 8 ids asked`() = runTest {
        val r = Registry(this)
        r.audio.isPhoneCallActive.value = true
        val ids = List(9) { anId() }
        for (id in ids) {
            val started = async { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }
            runCurrent()
            assertThat(started.await()).isEqualTo(CallStart.PhoneCallActive)
        }
        assertThat(async { r.registry.startOutcome(ids.first()) }.also { runCurrent() }.await()).isNull()
        assertThat(async { r.registry.startOutcome(ids[1]) }.also { runCurrent() }.await()).isEqualTo(CallStart.PhoneCallActive)
        assertThat(async { r.registry.startOutcome(ids.last()) }.also { runCurrent() }.await()).isEqualTo(CallStart.PhoneCallActive)
    }

    // Check of a fix: a room called again joins its start, which is the latest ask again
    @Test
    fun `a room called again after another Call took over is the call again`() = runTest {
        val r = Registry(this)
        val gate = CompletableDeferred<Boolean>()
        val a = anId()
        r.sessions.opens = { id -> if (id == a) gate.await() else true }
        val first = async { r.registry.start(a, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val b = anId()
        assertThat(async { r.registry.start(b, ME, OTHER_ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()).isEqualTo(CallStart.Started(b))
        val again = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        gate.complete(true)
        runCurrent()
        assertThat(first.await()).isEqualTo(CallStart.Started(a))
        assertThat(again.await()).isEqualTo(CallStart.Started(a))
        assertThat(r.registry.slots.value.active?.id).isEqualTo(a)
    }

    // Check of a fix: a screen recreated after a double tap asks for the start under way, which names its real id
    @Test
    fun `a joined start's outcome names the first start's call, also once it is over`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { _ ->
            delay(1_000)
            true
        }
        val a = anId()
        val joined = anId()
        val first = async { r.registry.start(a, ME, ROOM, CallMedia.AUDIO) }
        val second = async { r.registry.start(joined, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val underWay = async { r.registry.startOutcome(joined) }
        advanceTimeBy(2_000)
        assertThat(first.await()).isEqualTo(CallStart.Started(a))
        assertThat(second.await()).isEqualTo(CallStart.Started(a))
        assertThat(underWay.await()).isEqualTo(CallStart.Started(a))
        // Read after it is over too: an outcome that landed while its screen was being recreated
        assertThat(async { r.registry.startOutcome(joined) }.also { runCurrent() }.await()).isEqualTo(CallStart.Started(a))
        assertThat(async { r.registry.startOutcome(anId()) }.also { runCurrent() }.await()).isNull()
    }

    // Check of a fix: a session whose start throws leaves no watcher to put its call back
    @Test
    fun `a session whose start throws leaves no call behind, and its room can be called again`() = runTest {
        val r = Registry(this)
        r.sessions.startThrows = true
        val a = anId()
        val first = async { r.registry.start(a, ME, ROOM, CallMedia.AUDIO) }
        advanceTimeBy(5_000)
        assertThat(first.await()).isEqualTo(CallStart.Gone)
        assertThat(r.registry.calls.value).isEmpty()
        assertThat(r.registry.slots.value.active).isNull()
        assertThat(r.registry.slots.value.ending).isEmpty()
        assertThat(r.service.dropped).containsExactly(a)
        assertThat(r.sessions.discarded).containsExactly(a)
        r.sessions.startThrows = false
        val b = anId()
        val second = async { r.registry.start(b, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        assertThat(second.await()).isEqualTo(CallStart.Started(b))
    }

    // endregion
}
