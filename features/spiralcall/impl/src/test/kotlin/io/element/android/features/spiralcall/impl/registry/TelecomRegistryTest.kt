/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.features.spiralcall.core.TelecomStep
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.impl.session.FakeSpiralRtcSession
import io.element.android.features.spiralcall.impl.session.OWN_MEMBERSHIP
import io.element.android.features.spiralcall.impl.session.PEER_IDENTITY
import io.element.android.features.spiralcall.impl.session.PEER_MEMBERSHIP
import io.element.android.features.spiralcall.impl.session.PEER_USER
import io.element.android.features.spiralcall.impl.telecom.CallLogKind
import io.element.android.features.spiralcall.impl.telecom.CallSubject
import io.element.android.features.spiralcall.impl.telecom.TelecomCallAttributes
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Android 1.0.1 T1 (§ 2): the registry tells Telecom every step of its slots, and takes Telecom's asks as its own commands. */
class TelecomRegistryTest {
    private suspend fun TestScope.ringing(r: Registry, eventId: String = "\$ring1", room: RoomId = ROOM, isVideo: Boolean = false): String {
        r.registry.ring(aRing(eventId = eventId, room = room, isVideo = isVideo))
        runCurrent()
        return r.ringingId!!
    }

    private suspend fun TestScope.answered(r: Registry, eventId: String, room: RoomId): String {
        val id = ringing(r, eventId, room)
        async { r.registry.answer(id) }.also { runCurrent() }.await()
        advanceTimeBy(1_000)
        return id
    }

    @Test
    fun `a ring is added to Telecom, described with its title and kind`() = runTest {
        val r = Registry(this)
        val id = ringing(r, isVideo = true)
        assertThat(r.telecom.steps.filterIsInstance<TelecomStep.AddIncoming>().single().id).isEqualTo(id)
        val dm = CallSubject(ME, ROOM, UserId(PEER_USER), CallLogKind.DIRECT)
        val described = r.telecom.actions.describe(id, isIncoming = true)!!
        assertThat(described.copy(ring = null)).isEqualTo(TelecomCallAttributes("Mira", isIncoming = true, isVideo = true, subject = dm))
        // The ring's own event and time, by which the account's history knows the call
        assertThat(described.ring).isEqualTo(aRing().let { SpiralCallQuery(it.eventId, it.timestamp) })
    }

    // T3 (§ 3): who a ring is with, for the call log's row and its redial
    @Test
    fun `a ring from an assistant, in a group, or in a room that can't say is described as such`() = runTest {
        val r = Registry(this)
        val agent = UserId("@agent-mira:spiral.test")
        r.registry.ring(aRing(sender = agent.value))
        runCurrent()
        val id = r.ringingId!!
        assertThat(r.telecom.actions.describe(id, isIncoming = true)!!.subject).isEqualTo(CallSubject(ME, ROOM, agent, CallLogKind.ASSISTANT))
        r.rooms.isDm = false
        assertThat(r.telecom.actions.describe(id, isIncoming = true)!!.subject).isEqualTo(CallSubject(ME, ROOM, null, CallLogKind.GROUP))
        r.rooms.isDm = null
        assertThat(r.telecom.actions.describe(id, isIncoming = true)!!.subject).isEqualTo(CallSubject(ME, ROOM, null, CallLogKind.UNKNOWN))
    }

    @Test
    fun `answering on the screen answers in Telecom, and hanging up disconnects it on this side`() = runTest {
        val r = Registry(this)
        val id = answered(r, "\$ring1", ROOM)
        assertThat(r.telecom.steps).contains(TelecomStep.Answer(id))
        r.registry.hangUp(id)
        advanceTimeBy(5_000)
        assertThat(r.telecom.steps.last()).isEqualTo(TelecomStep.Disconnect(id, TelecomEnd.LOCAL))
    }

    @Test
    fun `Telecom's answer (a headset, a car) answers the ring, true once the slots took it`() = runTest {
        val r = Registry(this)
        val id = ringing(r)
        val answer = async { r.telecom.actions.answer(id) }
        runCurrent()
        assertThat(answer.await()).isTrue()
        assertThat(r.service.started).containsExactly(id)
        assertThat(r.registry.slots.value.ringing).isNull()
    }

    @Test
    fun `Telecom's answer the service refuses is false, and the ring goes on`() = runTest {
        val r = Registry(this)
        r.service.startResult = false
        val id = ringing(r)
        val answer = async { r.telecom.actions.answer(id) }
        runCurrent()
        assertThat(answer.await()).isFalse()
        assertThat(r.ringingId).isEqualTo(id)
    }

    @Test
    fun `a headset's reject declines the ring, Telecom's own end of it is a missed call`() = runTest {
        val r = Registry(this)
        val declined = ringing(r)
        r.telecom.actions.ended(declined, isRejected = true)
        runCurrent()
        assertThat(r.rooms.declined).containsExactly(EventId("\$ring1"))
        assertThat(r.telecom.steps.last()).isEqualTo(TelecomStep.Disconnect(declined, TelecomEnd.REJECTED))

        val missed = ringing(r, eventId = "\$ring2")
        r.telecom.actions.ended(missed, isRejected = false)
        runCurrent()
        assertThat(r.missedEvents).containsExactly(EventId("\$ring2"))
        assertThat(r.rooms.declined).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `Telecom's end of a call hangs it up`() = runTest {
        val r = Registry(this)
        val id = answered(r, "\$ring1", ROOM)
        r.telecom.actions.ended(id, isRejected = false)
        advanceTimeBy(5_000)
        assertThat(r.registry.calls.value).doesNotContainKey(id)
    }

    @Test
    fun `Telecom making the held call active swaps the two calls`() = runTest {
        val r = Registry(this)
        val first = answered(r, "\$first", ROOM)
        val second = answered(r, "\$second", OTHER_ROOM)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(first)
        r.telecom.actions.resume(first)
        advanceTimeBy(1_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(first)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(second)
        assertThat(r.telecom.steps).containsAtLeast(TelecomStep.Hold(second), TelecomStep.Resume(first)).inOrder()
    }

    @Test
    fun `an outgoing call is added to Telecom with its title, and Telecom hears when it connects`() = runTest {
        val r = Registry(this)
        val start = async { r.registry.start(anId(), ME, ROOM, CallMedia.VIDEO) }
        runCurrent()
        val id = (start.await() as CallStart.Started).id
        assertThat(r.telecom.steps.filterIsInstance<TelecomStep.AddOutgoing>().single().id).isEqualTo(id)
        assertThat(r.telecom.actions.describe(id, isIncoming = false)).isEqualTo(
            TelecomCallAttributes("Mira", isIncoming = false, isVideo = true, subject = CallSubject(ME, ROOM, UserId(PEER_USER), CallLogKind.DIRECT))
        )
        assertThat(r.telecom.connected).doesNotContain(id)

        advanceTimeBy(1_000)
        r.sessions.rtcs.getValue(id).send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
        r.sessions.transports.getValue(id).apply {
            participants = listOf(TransportParticipant(PEER_IDENTITY))
            send(TransportEvent.Changed)
        }
        advanceTimeBy(1_000)
        assertThat(r.telecom.connected).contains(id)
        // The event this phone sent; when the server had it isn't known here
        assertThat(r.telecom.rang).containsExactly(id to SpiralCallQuery(FakeSpiralRtcSession.RING_EVENT, rangMillis = null))
    }

    @Test
    fun `a sign-out ends the showing ring in Telecom on this side`() = runTest {
        val r = Registry(this)
        val id = ringing(r)
        r.registry.endAll()
        assertThat(r.telecom.steps.last()).isEqualTo(TelecomStep.Disconnect(id, TelecomEnd.LOCAL))
    }
}
