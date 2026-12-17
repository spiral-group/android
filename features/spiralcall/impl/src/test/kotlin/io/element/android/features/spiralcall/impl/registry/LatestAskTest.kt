/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The user's latest ask (W7 § 8.4), as the person meets it: each row is what they did, in order, and which call is on at the
 * end, worked out by hand. The screen leaves its start before a Call from another chat, an open or End; after Back it is gone,
 * and leaves nothing. Every row also checks that whatever a losing ask opened or started was given back.
 */
class LatestAskTest {
    @Test
    fun `the call that is on is the person's latest ask that came to something`() {
        rows.forEach { row -> runTest { play(row) } }
    }

    private val rows = listOf(
        // Two Calls, the screen up: the second leaves the first
        Row("Call A, Call B over it; B opens, then A", call(A), callOver(B, A), opens(B), opens(A), on = B),
        Row("Call A, Call B over it; A opens, then B", call(A), callOver(B, A), opens(A), opens(B), on = B),
        Row("Call A, Call B over it; B fails, then A opens", call(A), callOver(B, A), fails(B), opens(A), on = null),
        Row("Call A, Call B over it; A opens, then B fails", call(A), callOver(B, A), opens(A), fails(B), on = null),
        Row("Call A, Call B over it in a phone call; A opens", call(A), callOver(B, A, inPhoneCall = true), opens(A), on = null),
        Row("Call A, End while it connects; A opens", call(A), Leave(A), opens(A), on = null),
        // Two Calls, Back between them: Back minimises, so nothing left the first; it goes on with the bar, as a call that is on
        Row("Call A, Back, Call B; B opens, then A", call(A), call(B), opens(B), opens(A), on = B),
        Row("Call A, Back, Call B; B fails, then A opens (A goes on with the bar)", call(A), call(B), fails(B), opens(A), on = A),
        Row("Call A, Back, Call B; A opens, then B fails", call(A), call(B), opens(A), fails(B), on = null),
        Row("Call A, Back, Call B in a phone call; A opens (A goes on with the bar)", call(A), call(B, inPhoneCall = true), opens(A), on = A),
        // A Call and an answer
        Row("Call A, answer; the answer opens, then A", call(A), answer(), opens(RING), opens(A), on = RING),
        Row("Call A, answer; the answer fails, then A opens", call(A), answer(), fails(RING), opens(A), on = A),
        Row("Call A, answer; A opens, then the answer", call(A), answer(), opens(A), opens(RING), on = RING),
        Row("Call A, answer; A opens, then the answer fails", call(A), answer(), opens(A), fails(RING), on = null),
        Row("Call A, answer a ring that stopped; A opens", call(A), answer(stopped = true), opens(A), on = A),
        Row("answer, Call A; A opens, then the answer", answer(), call(A), opens(A), opens(RING), on = A),
        Row("answer, Call A; A fails, then the answer opens", answer(), call(A), fails(A), opens(RING), on = RING),
        Row("answer, Call A; the answer opens, then A", answer(), call(A), opens(RING), opens(A), on = A),
        Row("answer, Call A; the answer opens, then A fails", answer(), call(A), opens(RING), fails(A), on = null),
        Row("answer, Call A in a phone call; the answer opens", answer(), call(A, inPhoneCall = true), opens(RING), on = RING),
        // A call that is on (C), opened by its bar or by Join in its room
        Row("Call A, open C over it; A opens", call(A), Leave(A), Open, opens(A), on = C),
        Row("open C, Call A; A opens", Open, call(A), opens(A), on = A),
        Row("open C, Call A; A fails", Open, call(A), fails(A), on = C),
        Row("answer, open C; the answer opens", answer(), Open, opens(RING), on = C),
        Row("answer, Join in C's room; the answer opens", answer(), JoinC, opens(RING), on = C),
        Row("open C, answer; the answer opens", Open, answer(), opens(RING), on = RING),
        Row("open C, answer; the answer fails", Open, answer(), fails(RING), on = C),
        Row("answer, open the bar of a call that ended; the answer opens", answer(), OpenEnded, opens(RING), on = RING),
        // Three asks
        Row("answer, open C, Call A; A fails, then the answer opens", answer(), Open, call(A), fails(A), opens(RING), on = C),
        Row("Call A, Back, Call B, answer; the answer fails, B fails, A opens", call(A), call(B), answer(), fails(RING), fails(B), opens(A), on = A),
        Row("Call A, Back, Call B, answer; B fails, the answer opens, then A", call(A), call(B), answer(), fails(B), opens(RING), opens(A), on = RING),
        // Asked again
        Row("Call A, Call B over it, Call A again over B; B opens, then A", call(A), callOver(B, A), callOver(A, B), opens(B), opens(A), on = A),
        Row("Call A, End, Call A again; A opens", call(A), Leave(A), call(A), opens(A), on = A),
        // Sign-out or the task removed while asks are under way
        Row("Call A, sign out; A opens", call(A), EndAll, opens(A), on = null),
        // Also refused by the slots, whose EndAll clears the accepted answer: the registry's own guard shows in the rows with a Call
        Row("answer, sign out; the answer opens", answer(), EndAll, opens(RING), on = null),
        Row("Call A, sign out, Call B; B opens, then A", call(A), EndAll, call(B), opens(B), opens(A), on = B),
        Row("answer, Call A, sign out; A opens, then the answer", answer(), call(A), EndAll, opens(A), opens(RING), on = null),
    )

    private suspend fun TestScope.play(row: Row) {
        val r = Registry(this)
        r.rooms.rooms[roomOf.getValue(RING)] = FakeCallRoom()
        val gates = mutableMapOf<String, CompletableDeferred<Boolean>>()
        r.sessions.opens = { id -> gates.getOrPut(id) { CompletableDeferred() }.await() }
        // The id each name's call has: a start's own, the ring's, C's
        val idOf = mutableMapOf<Name, String>()
        val underWay = mutableSetOf<Name>()
        if (row.steps.any { it == Open || it == JoinC } || row.on == C) {
            val id = anId().also { idOf[C] = it }
            gates[id] = CompletableDeferred(true)
            async { r.registry.start(id, ME, roomOf.getValue(C), CallMedia.AUDIO) }.also { runCurrent() }.await()
        }
        r.registry.ring(aRing(room = roomOf.getValue(RING)))
        runCurrent()
        idOf[RING] = r.ringingId!!

        for (step in row.steps) {
            when (step) {
                is Start -> {
                    // The screen leaves the start it showed first
                    step.over?.let { r.registry.abandonStart(idOf.getValue(it)) }
                    val id = anId()
                    // A start of a room whose start is under way joins it: the call keeps the first start's id
                    if (step.name !in underWay) idOf[step.name] = id
                    if (step.inPhoneCall) r.audio.isPhoneCallActive.value = true else underWay += step.name
                    launch { r.registry.start(id, ME, roomOf.getValue(step.name), CallMedia.AUDIO) }
                    runCurrent()
                    r.audio.isPhoneCallActive.value = false
                }
                is Answer -> launch { r.registry.answer(if (step.stopped) "a-ring-that-stopped" else idOf.getValue(RING)) }.also { runCurrent() }
                is Ends -> {
                    gates.getOrPut(idOf.getValue(step.name)) { CompletableDeferred() }.complete(step.opens)
                    underWay -= step.name
                    runCurrent()
                }
                is Leave -> r.registry.abandonStart(idOf.getValue(step.name)).also { runCurrent() }
                Open -> r.registry.opened(idOf.getValue(C)).also { runCurrent() }
                OpenEnded -> r.registry.opened("a-call-that-ended").also { runCurrent() }
                JoinC -> launch { r.registry.start(anId(), ME, roomOf.getValue(C), CallMedia.AUDIO) }.also { runCurrent() }
                EndAll -> launch { r.registry.endAll() }.also { runCurrent() }
            }
        }

        val message = row.title
        assertWithMessage(message).that(r.registry.slots.value.active?.id).isEqualTo(row.on?.let(idOf::getValue))
        // Nothing left without a screen or a notification: what a losing ask opened or started is given back
        val registered = setOfNotNull(row.on?.let(idOf::getValue), idOf[C])
        assertWithMessage(message).that(r.sessions.discarded).containsAtLeastElementsIn(r.sessions.opened - registered)
        assertWithMessage(message).that(r.service.dropped).containsAtLeastElementsIn(r.service.started - registered)
    }

    private enum class Name { A, B, RING, C }

    private sealed interface Step

    /** Call in [name]'s room; [over]: the screen showed that start, and leaves it first. */
    private data class Start(val name: Name, val over: Name?, val inPhoneCall: Boolean) : Step

    private data class Answer(val stopped: Boolean) : Step

    /** [name]'s room opens, or fails to. */
    private data class Ends(val name: Name, val opens: Boolean) : Step

    /** The screen leaves [name]'s start: End while it connects, or before showing another call. */
    private data class Leave(val name: Name) : Step

    private data object Open : Step

    private data object OpenEnded : Step

    private data object JoinC : Step

    private data object EndAll : Step

    private class Row(val title: String, vararg steps: Step, val on: Name?) {
        val steps = steps.toList()
    }

    private companion object {
        val A = Name.A
        val B = Name.B
        val RING = Name.RING
        val C = Name.C
        val roomOf = mapOf(
            A to ROOM,
            B to OTHER_ROOM,
            RING to RoomId("!ring:spiral.test"),
            C to RoomId("!on:spiral.test"),
        )

        fun call(name: Name, inPhoneCall: Boolean = false): Step = Start(name, over = null, inPhoneCall = inPhoneCall)

        fun callOver(name: Name, over: Name, inPhoneCall: Boolean = false): Step = Start(name, over, inPhoneCall)

        fun answer(stopped: Boolean = false): Step = Answer(stopped)

        fun opens(name: Name): Step = Ends(name, opens = true)

        fun fails(name: Name): Step = Ends(name, opens = false)
    }
}
