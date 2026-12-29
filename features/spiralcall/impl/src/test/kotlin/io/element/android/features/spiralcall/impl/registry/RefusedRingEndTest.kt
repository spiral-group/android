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
import io.element.android.features.spiralcall.impl.session.OWN_USER
import io.element.android.features.spiralcall.impl.session.PEER_USER
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Test

/**
 * A ring that couldn't be placed waits for the person (iOS 1.0.5): minimised, its screen comes back for the alert instead of the
 * call ending silently; a parked call's refused ring ends that call.
 */
class RefusedRingEndTest {
    private val refused = { Result.failure<Unit>(SpiralRtcJoinException.RingRefused(UserId(PEER_USER), insecureDevices = null)) }

    @Test
    fun `a refused ring of a call minimised to the bar opens its screen on the end`() = runTest {
        val r = Registry(this)
        val id = refusedStart(r)
        assertThat(r.registry.ended.value.getValue(id).state.end).isEqualTo(CallEnd.Failed(CallFailure.RING_REFUSED))
        assertThat(r.service.endsShown).containsExactly(id)
    }

    @Test
    fun `a refused ring of a call in the floating window brings its screen back`() = runTest {
        val r = Registry(this)
        r.registry.callScreenStarted()
        r.registry.callScreenInWindow(true)
        val id = refusedStart(r)
        assertThat(r.service.endsShown).containsExactly(id)
    }

    @Test
    fun `keys that couldn't be shared wait for the person too`() = runTest {
        val r = Registry(this)
        val id = refusedStart(r) { Result.failure(SpiralRtcJoinException.RingKeysNotShared()) }
        assertThat(r.service.endsShown).containsExactly(id)
    }

    @Test
    fun `the call screen in front shows the alert itself, and nothing opens`() = runTest {
        val r = Registry(this)
        r.registry.callScreenStarted()
        refusedStart(r)
        assertThat(r.service.endsShown).isEmpty()
    }

    // D9 (operator, 2026-12-21): in the background Android starts no screen, so a notification says the end instead
    @Test
    fun `with the app in the background nothing opens, and a notification says the refused ring`() = runTest {
        val r = Registry(this)
        r.foreground.givenIsInForeground(false)
        val id = refusedStart(r)
        assertThat(r.service.endsShown).isEmpty()
        assertThat(r.service.endsNotified).containsExactly(id)
    }

    @Test
    fun `keys that couldn't be shared are notified in the background too`() = runTest {
        val r = Registry(this)
        r.foreground.givenIsInForeground(false)
        val id = refusedStart(r) { Result.failure(SpiralRtcJoinException.RingKeysNotShared()) }
        assertThat(r.service.endsNotified).containsExactly(id)
    }

    @Test
    fun `a refusal in front is the screen's to say, notified never`() = runTest {
        val minimised = Registry(this)
        refusedStart(minimised)
        assertThat(minimised.service.endsNotified).isEmpty()

        val inFront = Registry(this)
        inFront.registry.callScreenStarted()
        refusedStart(inFront)
        assertThat(inFront.service.endsNotified).isEmpty()
    }

    @Test
    fun `in the background a hang-up, the person's own cancel or a ring nobody took is not notified`() = runTest {
        val hungUp = Registry(this)
        hungUp.foreground.givenIsInForeground(false)
        val started = async { hungUp.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val id = (started.await() as CallStart.Started).id
        advanceTimeBy(1_000)
        hungUp.registry.hangUp(id)
        advanceTimeBy(5_000)
        assertThat(hungUp.registry.ended.value).containsKey(id)

        val cancelled = Registry(this)
        cancelled.foreground.givenIsInForeground(false)
        cancelled.sessions.join = {
            delay(10_000)
            Result.success(Unit)
        }
        val ringing = async { cancelled.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val ringingId = (ringing.await() as CallStart.Started).id
        advanceTimeBy(1_000)
        cancelled.registry.hangUp(ringingId)
        advanceTimeBy(15_000)
        assertThat(cancelled.registry.ended.value).containsKey(ringingId)

        val timedOut = Registry(this)
        timedOut.foreground.givenIsInForeground(false)
        refusedStart(timedOut) { Result.failure(SpiralRtcJoinException.TimedOut()) }

        assertThat(hungUp.service.endsNotified).isEmpty()
        assertThat(cancelled.service.endsNotified).isEmpty()
        assertThat(timedOut.service.endsNotified).isEmpty()
    }

    @Test
    fun `one notification per call, however long its end is kept`() = runTest {
        val r = Registry(this)
        r.foreground.givenIsInForeground(false)
        val id = refusedStart(r)
        advanceTimeBy(60_000)
        r.foreground.givenIsInForeground(true)
        r.foreground.givenIsInForeground(false)
        advanceTimeBy(60_000)
        assertThat(r.service.endsNotified).containsExactly(id)
    }

    @Test
    fun `another call started in the room clears its refused call's notification`() = runTest {
        val r = Registry(this)
        r.foreground.givenIsInForeground(false)
        refusedStart(r)
        r.service.endsCleared.clear()
        r.sessions.join = null
        async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }.also { runCurrent() }.await()
        assertThat(r.service.endsCleared).containsExactly(ME to ROOM)
    }

    // D9's review: a call answered in the room has made the refused call's notice stale, as a call started there does
    @Test
    fun `answering a call in the room clears its refused call's notification`() = runTest {
        val r = Registry(this)
        r.foreground.givenIsInForeground(false)
        refusedStart(r)
        r.service.endsCleared.clear()
        r.sessions.join = null
        r.registry.ring(aRing(eventId = "\$again"))
        runCurrent()
        async { r.registry.answer(r.ringingId!!) }.also { runCurrent() }.await()
        assertThat(r.service.endsCleared).containsExactly(ME to ROOM)
    }

    // D9's review: sign-out or the account's removal takes its notices with it; Element's own sweep doesn't see them
    @Test
    fun `signing out clears the account's refused call notifications`() = runTest {
        val r = Registry(this)
        r.foreground.givenIsInForeground(false)
        refusedStart(r)
        r.sessionObserver.onSessionDeleted(OWN_USER)
        runCurrent()
        assertThat(r.service.sessionsCleared).containsExactly(ME)
    }

    @Test
    fun `a refused ring that sign-out let go is not notified either`() = runTest {
        val r = Registry(this)
        r.foreground.givenIsInForeground(false)
        r.sessions.join = {
            launch { r.registry.endAll() }
            yield()
            refused()
        }
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        started.await()
        advanceTimeBy(5_000)
        assertThat(r.service.endsNotified).isEmpty()
    }

    @Test
    fun `a failure that closes by itself opens nothing`() = runTest {
        val r = Registry(this)
        refusedStart(r) { Result.failure(SpiralRtcJoinException.TimedOut()) }
        assertThat(r.service.endsShown).isEmpty()
    }

    @Test
    fun `a parked call's refused ring ends that call and opens nothing over the live one`() = runTest {
        val r = Registry(this)
        r.sessions.join = {
            delay(3_000)
            refused()
        }
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val parked = (started.await() as CallStart.Started).id
        // A ring answered while the start still joins parks it
        r.sessions.join = null
        r.registry.ring(aRing(eventId = "\$second", room = OTHER_ROOM))
        runCurrent()
        val live = r.ringingId!!
        async { r.registry.answer(live) }.also { runCurrent() }.await()
        advanceTimeBy(1_000)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(parked)

        advanceTimeBy(3_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(live)
        assertThat(r.registry.ended.value.getValue(parked).state.end).isEqualTo(CallEnd.Failed(CallFailure.RING_REFUSED))
        assertThat(r.registry.slots.value.held).isNull()
        assertThat(r.service.endsShown).isEmpty()
    }

    @Test
    fun `a refused ring that sign-out let go opens nothing`() = runTest {
        val r = Registry(this)
        r.sessions.join = {
            // Sign-out lets the account's calls go while the ring is refused: its end is not kept, so no screen asks for it
            launch { r.registry.endAll() }
            yield()
            refused()
        }
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val id = (started.await() as CallStart.Started).id
        advanceTimeBy(5_000)
        assertThat(r.registry.ended.value).doesNotContainKey(id)
        assertThat(r.service.endsShown).isEmpty()
    }

    /** A start whose join fails as [join] says (a refused ring by default), over; its id. */
    private suspend fun TestScope.refusedStart(r: Registry, join: () -> Result<Unit> = refused): String {
        r.sessions.join = { join() }
        val started = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        val id = (started.await() as CallStart.Started).id
        advanceTimeBy(1_000)
        return id
    }
}
