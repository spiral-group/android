/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Android 1.0.1 T1 (`core-telecom-and-contacts.md` § 2, the T0 record's corrections): what the slots tell Telecom. */
class CallTelecomRulesTest {
    private fun ring(id: String) = CallRef(id, "@me", "!$id", "\$$id")

    private fun outgoing(id: String) = CallRef(id, "@me", "!$id")

    /** Every event in turn from [start], with the Telecom steps of each, the calls ending as [ends] says. */
    private fun steps(start: Slots, events: List<SlotEvent>, ends: Map<String, CallEnd> = emptyMap()): Pair<Slots, List<TelecomStep>> {
        var slots = start
        val steps = mutableListOf<TelecomStep>()
        for (event in events) {
            val (next, effects) = slots.reduce(event, atMs = 0) { null }
            steps += telecomSteps(event, slots, next, effects) { ends[it] }
            slots = next
        }
        return slots to steps
    }

    private fun answered(id: String) = listOf(SlotEvent.Ring(ring(id), 30_000), SlotEvent.Answer(id), SlotEvent.Register(ring(id), activeCanBeHeld = true))

    @Test
    fun `every end a ring or a call can have is one of the four Telecom's disconnect takes`() {
        val allowed = setOf(TelecomEnd.LOCAL, TelecomEnd.REMOTE, TelecomEnd.MISSED, TelecomEnd.REJECTED)
        assertThat(RingOver.entries.map { it.telecomEnd }.toSet()).isEqualTo(allowed)
        assertThat(TelecomEnd.entries.toSet()).isEqualTo(allowed)
    }

    @Test
    fun `a ring's end says in Telecom what became of it`() {
        assertThat(RingOver.TIMEOUT.telecomEnd).isEqualTo(TelecomEnd.MISSED)
        assertThat(RingOver.CALLER_GONE.telecomEnd).isEqualTo(TelecomEnd.MISSED)
        assertThat(RingOver.REPLACED.telecomEnd).isEqualTo(TelecomEnd.MISSED)
        assertThat(RingOver.DECLINED_HERE.telecomEnd).isEqualTo(TelecomEnd.REJECTED)
        assertThat(RingOver.DECLINED_ELSEWHERE.telecomEnd).isEqualTo(TelecomEnd.REJECTED)
        // Telecom's ANSWERED_ELSEWHERE throws (T0): another side took the call, which is no missed call
        assertThat(RingOver.ANSWERED_ELSEWHERE.telecomEnd).isEqualTo(TelecomEnd.REMOTE)
        assertThat(RingOver.GIVEN_UP.telecomEnd).isEqualTo(TelecomEnd.LOCAL)
    }

    @Test
    fun `a call's end is this side's or the other's`() {
        assertThat(CallEnd.UserHungUp.telecomEnd).isEqualTo(TelecomEnd.LOCAL)
        assertThat(CallEnd.RemoteEnded.telecomEnd).isEqualTo(TelecomEnd.REMOTE)
        assertThat(CallEnd.EveryoneLeft.telecomEnd).isEqualTo(TelecomEnd.REMOTE)
        assertThat(CallEnd.Declined.telecomEnd).isEqualTo(TelecomEnd.REMOTE)
        assertThat(CallEnd.Unanswered.telecomEnd).isEqualTo(TelecomEnd.REMOTE)
        assertThat(CallEnd.ConnectionLost.telecomEnd).isEqualTo(TelecomEnd.LOCAL)
        assertThat(CallEnd.Failed(CallFailure.COULD_NOT_JOIN).telecomEnd).isEqualTo(TelecomEnd.LOCAL)
        assertThat((null as CallEnd?).telecomEnd).isEqualTo(TelecomEnd.LOCAL)
    }

    @Test
    fun `a ring is added as incoming, and answered here it is answered in Telecom, not disconnected`() {
        val (_, steps) = steps(Slots(), answered("a"))
        assertThat(steps).containsExactly(TelecomStep.AddIncoming(ring("a")), TelecomStep.Answer("a")).inOrder()
    }

    @Test
    fun `a ring declined here is rejected, one that times out is missed, one answered elsewhere is remote`() {
        val declined = steps(Slots(), listOf(SlotEvent.Ring(ring("a"), 30_000), SlotEvent.RingEnded("a", RingOver.DECLINED_HERE))).second
        assertThat(declined.last()).isEqualTo(TelecomStep.Disconnect("a", TelecomEnd.REJECTED))
        val missed = steps(Slots(), listOf(SlotEvent.Ring(ring("a"), 30_000), SlotEvent.RingEnded("a", RingOver.TIMEOUT))).second
        assertThat(missed.last()).isEqualTo(TelecomStep.Disconnect("a", TelecomEnd.MISSED))
        val elsewhere = steps(Slots(), listOf(SlotEvent.Ring(ring("a"), 30_000), SlotEvent.RingEnded("a", RingOver.ANSWERED_ELSEWHERE))).second
        assertThat(elsewhere.last()).isEqualTo(TelecomStep.Disconnect("a", TelecomEnd.REMOTE))
        val declinedElsewhere = steps(Slots(), listOf(SlotEvent.Ring(ring("a"), 30_000), SlotEvent.RingEnded("a", RingOver.DECLINED_ELSEWHERE))).second
        assertThat(declinedElsewhere.last()).isEqualTo(TelecomStep.Disconnect("a", TelecomEnd.REJECTED))
    }

    @Test
    fun `a ring replaced by a new ring of its room is missed, and the new one is added`() {
        val (_, steps) = steps(Slots(), listOf(SlotEvent.Ring(ring("a"), 30_000), SlotEvent.Ring(ring("a").copy(id = "b", ringEventId = "\$b"), 30_000)))
        assertThat(steps).containsExactly(
            TelecomStep.AddIncoming(ring("a")),
            TelecomStep.Disconnect("a", TelecomEnd.MISSED),
            TelecomStep.AddIncoming(ring("a").copy(id = "b", ringEventId = "\$b")),
        ).inOrder()
    }

    @Test
    fun `a kept ring is never a Telecom call until it rings`() {
        // a is held behind b; a ring for a's room is kept, not shown
        val (slots, _) = steps(Slots(), answered("a") + answered("b"))
        val (_, steps) = steps(slots, listOf(SlotEvent.Ring(ring("a").copy(id = "c", ringEventId = "\$c"), 30_000)))
        assertThat(steps).isEmpty()
    }

    @Test
    fun `an outgoing call is added once its session holds the active slot, and its end disconnects it with the session's end`() {
        val (slots, added) = steps(Slots(), listOf(SlotEvent.Register(outgoing("o"), activeCanBeHeld = false)))
        assertThat(added).containsExactly(TelecomStep.AddOutgoing(outgoing("o")))
        val (_, ended) = steps(slots, listOf(SlotEvent.Stopping("o"), SlotEvent.Ended("o")), ends = mapOf("o" to CallEnd.UserHungUp))
        assertThat(ended).containsExactly(TelecomStep.Disconnect("o", TelecomEnd.LOCAL))
    }

    @Test
    fun `a new outgoing call ends the ones before it in Telecom first, and each one's own end asks again`() {
        val slots = Slots(active = outgoing("a"), held = outgoing("h"))
        val (after, started) = steps(slots, listOf(SlotEvent.Register(outgoing("o"), activeCanBeHeld = false)))
        assertThat(started).containsExactly(
            TelecomStep.Disconnect("h", TelecomEnd.LOCAL),
            TelecomStep.Disconnect("a", TelecomEnd.LOCAL),
            TelecomStep.AddOutgoing(outgoing("o")),
        ).inOrder()
        // For one Telecom refused to end the first time (DefaultCallTelecom)
        val (_, ended) = steps(after, listOf(SlotEvent.Stopping("a"), SlotEvent.Ended("a")), ends = mapOf("a" to CallEnd.UserHungUp))
        assertThat(ended).containsExactly(TelecomStep.Disconnect("a", TelecomEnd.LOCAL))
    }

    @Test
    fun `an answered call ended by the other side is remote`() {
        val (slots, _) = steps(Slots(), answered("a"))
        val (_, ended) = steps(slots, listOf(SlotEvent.Stopping("a"), SlotEvent.Ended("a")), ends = mapOf("a" to CallEnd.RemoteEnded))
        assertThat(ended).containsExactly(TelecomStep.Disconnect("a", TelecomEnd.REMOTE))
    }

    @Test
    fun `a register refused by the slots adds nothing`() {
        // b's answer is under way; a stale outgoing register for a call that ended is ended, never added
        val (slots, _) = steps(Slots(), listOf(SlotEvent.Register(outgoing("o"), activeCanBeHeld = true), SlotEvent.Stopping("o"), SlotEvent.Ended("o")))
        val (_, again) = steps(slots, listOf(SlotEvent.Register(outgoing("o"), activeCanBeHeld = true)))
        assertThat(again.filterIsInstance<TelecomStep.AddOutgoing>()).isEmpty()
    }

    @Test
    fun `a second answered call holds the first in Telecom, and a swap holds one and resumes the other`() {
        val (slots, steps) = steps(Slots(), answered("a") + answered("b"))
        assertThat(steps.filterIsInstance<TelecomStep.Hold>()).containsExactly(TelecomStep.Hold("a"))
        val (_, swapped) = steps(slots, listOf(SlotEvent.Swap()))
        assertThat(swapped).containsExactly(TelecomStep.Hold("b"), TelecomStep.Resume("a")).inOrder()
    }

    @Test
    fun `the active call ending resumes the held one in Telecom`() {
        val (slots, _) = steps(Slots(), answered("a") + answered("b"))
        val (_, steps) = steps(slots, listOf(SlotEvent.Stopping("b"), SlotEvent.Ended("b")), ends = mapOf("b" to CallEnd.RemoteEnded))
        assertThat(steps).containsExactly(TelecomStep.Resume("a"), TelecomStep.Disconnect("b", TelecomEnd.REMOTE)).inOrder()
    }

    @Test
    fun `an outgoing call to another room rejects the ring that showed, and one to the ring's own room ends it on this side`() {
        val other = steps(Slots(), listOf(SlotEvent.Ring(ring("a"), 30_000), SlotEvent.Register(outgoing("o"), activeCanBeHeld = false))).second
        assertThat(other).containsAtLeast(TelecomStep.Disconnect("a", TelecomEnd.REJECTED), TelecomStep.AddOutgoing(outgoing("o")))
        val sameRoom = SlotEvent.Register(outgoing("o").copy(roomId = "!a"), activeCanBeHeld = false)
        val same = steps(Slots(), listOf(SlotEvent.Ring(ring("a"), 30_000), sameRoom)).second
        assertThat(same).contains(TelecomStep.Disconnect("a", TelecomEnd.LOCAL))
    }

    @Test
    fun `a sign-out ends the showing ring on this side, and the calls with their sessions' ends`() {
        val (slots, _) = steps(Slots(), answered("a") + listOf(SlotEvent.Ring(ring("b"), 30_000)))
        val (_, steps) = steps(slots, listOf(SlotEvent.EndAll, SlotEvent.Ended("a")), ends = mapOf("a" to CallEnd.UserHungUp))
        assertThat(steps).containsExactly(TelecomStep.Disconnect("b", TelecomEnd.LOCAL), TelecomStep.Disconnect("a", TelecomEnd.LOCAL)).inOrder()
    }

    @Test
    fun `an answer given up before its session came is disconnected on this side`() {
        val (slots, _) = steps(Slots(), listOf(SlotEvent.Ring(ring("a"), 30_000), SlotEvent.Answer("a")))
        val (_, steps) = steps(slots, listOf(SlotEvent.AnswerGivenUp("a"), SlotEvent.Ended("a")))
        assertThat(steps).containsExactly(TelecomStep.Disconnect("a", TelecomEnd.LOCAL))
    }
}
