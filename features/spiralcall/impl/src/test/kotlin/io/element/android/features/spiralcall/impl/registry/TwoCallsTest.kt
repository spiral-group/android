/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.api.CurrentCall
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Two calls (K3-8, W7 § 8.4, vectors S2–S8) end to end: the registry's slots with real sessions over the session's fakes. The
 * second ring can't arrive live on Android until the Sygnal key (no push yet): these fakes are its only proof so far.
 */
class TwoCallsTest {
    // region S2, S5: answers over a call

    @Test
    fun `S2 answering a second ring holds the active call, the new one is active and its notification's`() = runTest {
        val r = Registry(this)
        val (first, second) = twoCalls(r)
        val slots = r.registry.slots.value
        assertThat(slots.active?.id).isEqualTo(second)
        assertThat(slots.held?.id).isEqualTo(first)
        assertThat(r.state(first)).isEqualTo(CallState.ON_HOLD)
        assertThat(r.sessions.microphones).contains("$first:false")
        assertThat(r.service.activated.last()).isEqualTo(second)
    }

    // Check of the K3c fixes: a call this device holds is its own too, so its room's tile offers no Join
    @Test
    fun `the room's call state knows the held call as this device's own`() = runTest {
        val r = Registry(this)
        twoCalls(r)
        assertThat(r.currentCall.calls.last()).isEqualTo(CurrentCall.RoomCall(OTHER_ROOM, heldRoomId = ROOM))
    }

    @Test
    fun `S5 answering a third call ends the held one, the active one is held`() = runTest {
        val r = Registry(this)
        val (first, second) = twoCalls(r)
        val third = answer(r, "\$third", THIRD_ROOM)
        advanceTimeBy(2_000)
        val slots = r.registry.slots.value
        assertThat(slots.active?.id).isEqualTo(third)
        assertThat(slots.held?.id).isEqualTo(second)
        assertThat(r.registry.calls.value).doesNotContainKey(first)
    }

    // endregion

    // region S3, S4: the waiting ring

    @Test
    fun `S3 a waiting ring is the call screen's banner while it is in front, and its quiet notification when it goes`() = runTest {
        val r = Registry(this)
        answer(r, "\$first", ROOM)
        r.registry.callScreenShown(true)
        r.registry.ring(aRing(eventId = "\$second", room = OTHER_ROOM))
        runCurrent()
        val ring = r.ringingId!!
        assertThat(r.registry.waitingRing.value?.id).isEqualTo(ring)
        assertThat(r.registry.waitingRing.value?.title).isEqualTo("Mira")
        assertThat(r.presenter.shown.filter { it.call.id == ring }).isEmpty()

        // Within the answered call's wait for its peer (10 s), so the call is still on
        advanceTimeBy(2_000)
        r.registry.callScreenShown(false)
        runCurrent()
        val posted = r.presenter.shown.single { it.call.id == ring }
        assertThat(posted.waiting).isTrue()
        // What is left of the ring's time, not all of it
        assertThat(posted.remainingMs).isEqualTo(28_000)

        r.registry.callScreenShown(true)
        runCurrent()
        assertThat(r.presenter.current).isNull()
    }

    // Check of the K3c fixes: the room lookup for the banner's words never holds back the ring's notification
    @Test
    fun `a waiting ring's notification doesn't wait for its room's lookup`() = runTest {
        val r = Registry(this)
        answer(r, "\$first", ROOM)
        r.rooms.isDmDelay = 10.seconds
        r.registry.ring(aRing(eventId = "\$second", room = OTHER_ROOM))
        runCurrent()
        val ring = r.ringingId!!
        assertThat(r.presenter.shown.single { it.call.id == ring }.waiting).isTrue()
    }

    @Test
    fun `a room that never says whether it is a DM holds a waiting ring's banner back for 2 s at most`() = runTest {
        val r = Registry(this)
        answer(r, "\$first", ROOM)
        r.rooms.isDmDelay = 1.hours
        r.registry.ring(aRing(eventId = "\$second", room = OTHER_ROOM))
        runCurrent()
        assertThat(r.registry.waitingRing.value).isNull()
        advanceTimeBy(2_001)
        assertThat(r.registry.waitingRing.value?.id).isEqualTo(r.ringingId)
    }

    @Test
    fun `the waiting tone plays while a waiting ring shows over a call, and stops with the ring`() = runTest {
        val r = Registry(this)
        answer(r, "\$first", ROOM)
        assertThat(r.waitingTone.playing).isNull()
        r.registry.ring(aRing(eventId = "\$second", room = OTHER_ROOM))
        runCurrent()
        assertThat(r.waitingTone.playing).isEqualTo(CallTone.WAITING)
        advanceTimeBy(31_000)
        assertThat(r.ringingId).isNull()
        assertThat(r.waitingTone.playing).isNull()
    }

    @Test
    fun `a ring without a call plays no waiting tone and is no banner`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.waitingTone.playing).isNull()
        assertThat(r.registry.waitingRing.value).isNull()
    }

    // K3c review M1: Ivan calls while I talk to Marta; I hang up on Marta: Ivan's ring rings, not silently to a missed call
    @Test
    fun `a call that ends while a ring waits makes it an ordinary ring at once, its ringtone on and the banner gone`() = runTest {
        val r = Registry(this)
        val marta = answer(r, "\$first", ROOM)
        r.registry.callScreenShown(true)
        r.registry.ring(aRing(eventId = "\$ivan", room = OTHER_ROOM))
        runCurrent()
        val ivan = r.ringingId!!
        assertThat(r.registry.waitingRing.value?.id).isEqualTo(ivan)
        r.registry.hangUp(marta)
        runCurrent()
        // Marta's call says its end for a while yet; Ivan's ring rings meanwhile
        assertThat(r.registry.slots.value.ending).contains(marta)
        assertThat(r.registry.waitingRing.value).isNull()
        assertThat(r.waitingTone.playing).isNull()
        val drawn = r.presenter.shown.last { it.call.id == ivan }
        assertThat(drawn.waiting).isFalse()
        assertThat(r.presenter.current).isEqualTo(ivan)
    }

    // Hardening (K3c review): while Marta's call says its end the call screen comes and goes; each redraw of Ivan's ringing
    // notification would start its ringtone over
    @Test
    fun `an ordinary ring is drawn once, however often the call screen comes and goes`() = runTest {
        val r = Registry(this)
        val marta = answer(r, "\$first", ROOM)
        r.registry.callScreenShown(true)
        r.registry.ring(aRing(eventId = "\$ivan", room = OTHER_ROOM))
        runCurrent()
        val ivan = r.ringingId!!
        r.registry.hangUp(marta)
        runCurrent()
        assertThat(r.presenter.shown.filter { it.call.id == ivan && !it.waiting }).hasSize(1)
        repeat(3) {
            r.registry.callScreenShown(false)
            runCurrent()
            r.registry.callScreenShown(true)
            runCurrent()
        }
        assertThat(r.presenter.shown.filter { it.call.id == ivan && !it.waiting }).hasSize(1)
        assertThat(r.presenter.current).isEqualTo(ivan)
    }

    // K3c review L7: an answer still opening is a call: a second ring waits behind it, quietly
    @Test
    fun `a ring while an answer is still opening is a waiting ring, with its banner and tone`() = runTest {
        val r = Registry(this)
        r.sessions.opens = {
            delay(5_000)
            true
        }
        r.registry.ring(aRing(eventId = "\$first", room = ROOM))
        runCurrent()
        val first = r.ringingId!!
        async { r.registry.answer(first) }
        runCurrent()
        assertThat(r.registry.slots.value.accepted?.id).isEqualTo(first)
        r.registry.ring(aRing(eventId = "\$second", room = OTHER_ROOM))
        runCurrent()
        val second = r.ringingId!!
        assertThat(r.presenter.shown.last { it.call.id == second }.waiting).isTrue()
        assertThat(r.registry.waitingRing.value?.id).isEqualTo(second)
        assertThat(r.waitingTone.playing).isEqualTo(CallTone.WAITING)
    }

    @Test
    fun `S4 declining the waiting ring sends the decline, the call goes on untouched`() = runTest {
        val r = Registry(this)
        val first = answer(r, "\$first", ROOM)
        r.registry.ring(aRing(eventId = "\$second", room = OTHER_ROOM))
        runCurrent()
        val ring = r.ringingId!!
        val declined = async { r.registry.decline(ring, null) }
        runCurrent()
        assertThat(declined.await()).isTrue()
        assertThat(r.rooms.declined).containsExactly(EventId("\$second"))
        assertThat(r.registry.waitingRing.value).isNull()
        assertThat(r.waitingTone.playing).isNull()
        assertThat(r.registry.slots.value.active?.id).isEqualTo(first)
        assertThat(r.state(first)).isNotEqualTo(CallState.ON_HOLD)
    }

    // endregion

    // region S6–S8: swap and ends

    // K3c review L2, L3: silent means the capture is off here, not a publish that may stall or fail on a bad link
    @Test
    fun `S6 a swap silences the active call's capture here before the other resumes, however long its mute's publish takes`() = runTest {
        val r = Registry(this)
        val (first, second) = twoCalls(r)
        r.sessions.microphones.clear()
        // Inside the publish bound, so the call goes on: what is measured is that the resume doesn't wait for it
        r.sessions.microphoneOffDelay = 5.seconds
        r.registry.swap()
        runCurrent()
        // The publish of the mute is stalled; the capture is silent already, and the other call resumed without waiting for it
        val heard = r.sessions.microphones
        assertThat(heard).contains("$second:silenced")
        assertThat(heard).contains("$first:true")
        assertThat(heard.indexOf("$second:silenced")).isLessThan(heard.indexOf("$first:true"))
        advanceTimeBy(6_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(first)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(second)
        assertThat(r.state(second)).isEqualTo(CallState.ON_HOLD)
        assertThat(r.state(first)).isNotEqualTo(CallState.ON_HOLD)
        assertThat(r.service.activated.last()).isEqualTo(first)
    }

    @Test
    fun `a swap and a swap back leave the first call parked and silent, the second live`() = runTest {
        val r = Registry(this)
        val (first, second) = twoCalls(r)
        r.sessions.microphoneOffDelay = 500.milliseconds
        r.registry.swap()
        runCurrent()
        r.registry.swap()
        advanceTimeBy(5_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(second)
        assertThat(r.state(first)).isEqualTo(CallState.ON_HOLD)
        assertThat(r.state(second)).isNotEqualTo(CallState.ON_HOLD)
        assertThat(r.sessions.microphones.last { it.startsWith(first) }).isEqualTo("$first:false")
    }

    // K3c review L8: the held call opened by its id (its screen asked for) is swapped in
    @Test
    fun `opening the held call by its id swaps it in`() = runTest {
        val r = Registry(this)
        val (first, second) = twoCalls(r)
        r.registry.opened(first)
        advanceTimeBy(1_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(first)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(second)
    }

    @Test
    fun `S7 the active call's end resumes the held one by itself`() = runTest {
        val r = Registry(this)
        val (first, second) = twoCalls(r)
        r.registry.hangUp(second)
        advanceTimeBy(2_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(first)
        assertThat(r.registry.slots.value.held).isNull()
        assertThat(r.state(first)).isNotEqualTo(CallState.ON_HOLD)
        assertThat(r.sessions.microphones.last()).isEqualTo("$first:true")
        assertThat(r.service.activated.last()).isEqualTo(first)
    }

    @Test
    fun `S8 the held call's end leaves the active one alone`() = runTest {
        val r = Registry(this)
        val (first, second) = twoCalls(r)
        r.registry.hangUp(first)
        advanceTimeBy(2_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(second)
        assertThat(r.registry.slots.value.held).isNull()
        assertThat(r.state(second)).isNotEqualTo(CallState.ON_HOLD)
    }

    @Test
    fun `Call in the held call's room swaps it in`() = runTest {
        val r = Registry(this)
        val (first, _) = twoCalls(r)
        val again = async { r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        assertThat(again.await()).isEqualTo(CallStart.Started(first))
        advanceTimeBy(1_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(first)
        assertThat(r.sessions.opened).hasSize(2)
    }

    // endregion

    /** A call in [ROOM] answered, then one in [OTHER_ROOM] answered over it: the first is held. */
    private suspend fun TestScope.twoCalls(r: Registry): Pair<String, String> {
        val first = answer(r, "\$first", ROOM)
        val second = answer(r, "\$second", OTHER_ROOM)
        advanceTimeBy(1_000)
        return first to second
    }

    private suspend fun TestScope.answer(r: Registry, eventId: String, room: RoomId): String {
        r.registry.ring(aRing(eventId = eventId, room = room))
        runCurrent()
        val id = r.ringingId!!
        async { r.registry.answer(id) }.also { runCurrent() }.await()
        advanceTimeBy(1_000)
        return id
    }

    private fun Registry.state(id: String) = registry.calls.value[id]?.state?.state
}
