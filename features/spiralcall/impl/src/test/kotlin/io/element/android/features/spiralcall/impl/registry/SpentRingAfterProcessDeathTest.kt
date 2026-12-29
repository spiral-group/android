/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.session.OWN_USER
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

/**
 * A ring spent here rings nothing when its push comes again to a process started after this one died (1.0.5, iOS's «A spent
 * ring is forgotten when the process dies»). A push can come twice: the homeserver's pusher retries, and a push request
 * already fetched is queued again (`INSERT OR REPLACE`, status pending).
 */
class SpentRingAfterProcessDeathTest {
    @Test
    fun `a ring declined here doesn't ring again in the next process`() = runTest {
        val first = Registry(this)
        first.registry.ring(aRing())
        runCurrent()
        val declined = async { first.registry.decline(first.ringingId!!, aRing()) }
        runCurrent()
        declined.await()

        val next = nextProcess(first)
        assertThat(next.presenter.shown).isEmpty()
        assertThat(next.missedEvents).isEmpty()
        assertThat(next.registry.slots.value.ringing).isNull()
    }

    @Test
    fun `a ring answered here doesn't ring again in the next process`() = runTest {
        val first = Registry(this)
        first.registry.ring(aRing())
        runCurrent()
        val answer = async { first.registry.answer(first.ringingId!!) }
        runCurrent()
        answer.await()

        val next = nextProcess(first)
        assertThat(next.presenter.shown).isEmpty()
    }

    @Test
    fun `a ring missed here doesn't ring again in the next process`() = runTest {
        val first = Registry(this)
        first.registry.ring(aRing())
        runCurrent()
        advanceTimeBy(30_001)

        val next = nextProcess(first)
        assertThat(next.presenter.shown).isEmpty()
        assertThat(next.missedEvents).isEmpty()
    }

    @Test
    fun `a ring Telecom ended, a headset's reject or its own end, doesn't ring again in the next process`() = runTest {
        val first = Registry(this)
        first.registry.ring(aRing(eventId = "\$rejected"))
        runCurrent()
        first.telecom.actions.ended(first.ringingId!!, isRejected = true)
        runCurrent()
        first.registry.ring(aRing(eventId = "\$timedOut", timestamp = 1_700_000_001_000))
        runCurrent()
        first.telecom.actions.ended(first.ringingId!!, isRejected = false)
        runCurrent()
        assertThat(first.spentRings.spent[ME]).containsExactly(EventId("\$rejected"), EventId("\$timedOut"))

        val next = nextProcess(first, aRing(eventId = "\$rejected"))
        next.registry.ring(aRing(eventId = "\$timedOut", timestamp = 1_700_000_001_000))
        runCurrent()
        assertThat(next.presenter.shown).isEmpty()
    }

    @Test
    fun `a ring declined from the notification a dead process left doesn't ring when its push comes again`() = runTest {
        val r = Registry(this)
        val declined = async { r.registry.decline("a ring of the dead process", aRing()) }
        runCurrent()
        declined.await()
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.presenter.shown).isEmpty()
    }

    @Test
    fun `a ring swiped away past its end from the notification a dead process left doesn't ring when its push comes again`() = runTest {
        val r = Registry(this)
        advanceTimeBy(60_000)
        r.registry.dismissed("a ring of the dead process", aRing(), deadlineElapsedMs = 1_000)
        runCurrent()
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.presenter.shown).isEmpty()
    }

    @Test
    fun `another ring of the room still rings`() = runTest {
        val first = Registry(this)
        first.registry.ring(aRing())
        runCurrent()
        val declined = async { first.registry.decline(first.ringingId!!, aRing()) }
        runCurrent()
        declined.await()

        val next = nextProcess(first, aRing(eventId = "\$ring2"))
        assertThat(next.presenter.shown).hasSize(1)
    }

    @Test
    fun `spent rings that can't be read don't keep a ring from ringing`() = runTest {
        val spentRings = FakeSpentRings().apply { readFailure = IOException("unreadable") }
        val r = Registry(this, spentRings)
        r.registry.ring(aRing())
        runCurrent()
        assertThat(r.presenter.shown).hasSize(1)
    }

    @Test
    fun `sign-out forgets the account's spent rings, and keeps nothing it spends after`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing(eventId = "\$declined"))
        runCurrent()
        val declined = async { r.registry.decline(r.ringingId!!, aRing(eventId = "\$declined")) }
        runCurrent()
        declined.await()
        assertThat(r.spentRings.spent[ME]).containsExactly(EventId("\$declined"))

        r.rooms.isSignedIn = false
        val signOut = async { r.sessionObserver.onSessionDeleted(OWN_USER) }
        advanceTimeBy(5_000)
        signOut.await()
        assertThat(r.spentRings.spent[ME]).isNull()
        // The notification a dead process left, declined after the sign-out: the decline goes, nothing of the account is kept
        val late = async { r.registry.decline("a ring of the dead process", aRing(eventId = "\$late")) }
        runCurrent()
        late.await()
        assertThat(r.spentRings.spent[ME]).isNull()
    }

    @Test
    fun `each account keeps its own spent rings, and a sign-out forgets only its own`() = runTest {
        val r = Registry(this)
        r.registry.ring(aRing(eventId = "\$mine"))
        runCurrent()
        async { r.registry.decline(r.ringingId!!, aRing(eventId = "\$mine")) }.also { runCurrent() }.await()
        r.registry.ring(aRing(eventId = "\$theirs", room = OTHER_ROOM, session = OTHER_ME))
        runCurrent()
        async { r.registry.decline(r.ringingId!!, aRing(eventId = "\$theirs", room = OTHER_ROOM, session = OTHER_ME)) }.also { runCurrent() }.await()
        assertThat(r.spentRings.spent[ME]).containsExactly(EventId("\$mine"))
        assertThat(r.spentRings.spent[OTHER_ME]).containsExactly(EventId("\$theirs"))

        val signOut = async { r.sessionObserver.onSessionDeleted(OTHER_ME.value) }
        advanceTimeBy(5_000)
        signOut.await()
        assertThat(r.spentRings.spent[OTHER_ME]).isNull()
        assertThat(r.spentRings.spent[ME]).containsExactly(EventId("\$mine"))
    }

    @Test
    fun `a ring of one event to two accounts here is spent under both`() = runTest {
        val first = Registry(this)
        first.registry.ring(aRing())
        first.registry.ring(aRing(session = OTHER_ME))
        runCurrent()
        assertThat(first.presenter.shown).hasSize(1)
        async { first.registry.decline(first.ringingId!!, aRing()) }.also { runCurrent() }.await()
        assertThat(first.spentRings.spent[ME]).containsExactly(EventId("\$ring1"))
        assertThat(first.spentRings.spent[OTHER_ME]).containsExactly(EventId("\$ring1"))

        val next = nextProcess(first, aRing(session = OTHER_ME))
        assertThat(next.presenter.shown).isEmpty()
    }

    @Test
    fun `a ring's push to a second account after it was spent is kept under that account too`() = runTest {
        val first = Registry(this)
        first.registry.ring(aRing())
        runCurrent()
        async { first.registry.decline(first.ringingId!!, aRing()) }.also { runCurrent() }.await()
        first.registry.ring(aRing(session = OTHER_ME))
        runCurrent()
        assertThat(first.presenter.shown).hasSize(1)
        assertThat(first.spentRings.spent[OTHER_ME]).containsExactly(EventId("\$ring1"))
    }

    @Test
    fun `a spent ring pushed again still counts as its room ringing, so an older ring's decline stops being tried`() = runTest {
        val r = Registry(this, FakeSpentRings().apply { spent[ME] = mutableListOf(EventId("\$later")) })
        var tries = 0
        r.rooms.declineResult = {
            tries++
            DeclineSend.TRANSIENT
        }
        val declined = async { r.registry.decline("a ring of the dead process", aRing(eventId = "\$older")) }
        runCurrent()
        assertThat(tries).isEqualTo(1)
        r.registry.ring(aRing(eventId = "\$later", timestamp = 1_700_000_001_000))
        runCurrent()
        assertThat(r.presenter.shown).isEmpty()
        advanceTimeBy(30_000)
        declined.await()
        assertThat(tries).isEqualTo(1)
    }

    /** A new process over what [before] left, then the push of [ring] delivered again. */
    private fun TestScope.nextProcess(before: Registry, ring: IncomingRing = aRing()): Registry {
        val next = Registry(this, before.spentRings)
        next.registry.ring(ring)
        runCurrent()
        return next
    }
}
